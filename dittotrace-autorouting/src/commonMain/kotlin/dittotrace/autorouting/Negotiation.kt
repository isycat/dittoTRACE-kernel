package dittotrace.autorouting

import dittotrace.work.StopSign
import dittotrace.work.mapInParallel

/**
 * Routes all [plans] at once: at first each net takes the way it likes best, though others are on it. Then those in each other's way
 * look for other ones, again and again, and what many want gets dearer, until each net has its own. What it comes to does not
 * depend on how many threads work on it: only nets that are too far from each other to matter are routed at the same time.
 */
internal class Negotiation(
    private val ground: Ground,
    private val costs: Costs,
    private val distances: Distances,
    private val plans: List<NetPlan>,
    private val stop: StopSign,
    private val report: (Round) -> Unit,
) {
    /** What came of a round. */
    class Round(val number: Int, val clashes: Int, val open: Int)

    private class Worker(val search: PathSearch, val stamps: Stamps)

    private class Result(val clashes: Int, val failed: Int)

    /**
     * What is to be done for one net in a round: its links that are in the way of others, all that go with them, and the areas in which
     * ways are looked for then. What is outside of them does not matter to it, so others can be at work there.
     */
    private class Job(val plan: NetPlan, val bad: List<Link>, val loose: Set<Link>, val areas: List<Window>) {
        val extent: Int = areas.sumOf { it.width + it.height }

        fun meets(other: Job, gap: Int): Boolean = areas.any { mine -> other.areas.any { it.meets(mine, gap) } }
    }

    private val whole = ground.lattice.whole

    /** How far apart areas are so that no link in one leaves its mark where one in the other does. */
    private val gap = 2 * ((distances.largest / ground.lattice.pitch).toInt() + 2)

    fun run() {
        var best = Int.MAX_VALUE
        var lastGain = 0
        var present = FIRST_PRESSURE
        for (number in 0 until MOST_ROUNDS) {
            val round = round(number, Pressure(present.toInt(), isHard = false))
            if (round.clashes == 0 && round.open == 0 && number > 0) break
            if (number > 0 && round.clashes < best) {
                best = round.clashes
                lastGain = number
            }
            if (number - lastGain > PATIENCE || stop.isUp()) break
            present = minOf(present * GROWTH, MOST_PRESSURE)
        }
        round(MOST_ROUNDS, Pressure(0, isHard = true))
    }

    private fun round(number: Int, pressure: Pressure): Round {
        val jobs = mapInParallel(plans.size, { Stamps(ground, distances) }) { stamps, i -> jobFor(plans[i], stamps) }
            .filter { it.areas.isNotEmpty() }.sortedWith(compareBy({ it.extent }, { it.plan.number }))
        val needs = List(jobs.size) { i -> (0 until i).filter { jobs[i].meets(jobs[it], gap) }.toIntArray() }
        val results = mapInParallel(jobs.size, needs, { Worker(PathSearch(ground, costs), Stamps(ground, distances)) }) { worker, i, _ ->
            worker.renew(jobs[i], pressure)
        }
        return Round(number, results.sumOf { it.clashes }, results.sumOf { it.failed }).also(report)
    }

    private fun jobFor(plan: NetPlan, stamps: Stamps): Job {
        val bad = plan.links.filter { stamps.isInTheWay(it, plan.links) }
        val loose = plan.hangingOn(bad)
        val groups = plan.groups(plan.links.filter { it !in loose })
        val areas = ArrayList<Window>()
        for (missing in plan.missing) {
            if (missing.isShut || groups.of(missing.from) == groups.of(missing.to)) continue
            areas += missing.box.inflated(missing.margin, whole)
        }
        loose.mapTo(areas) { it.bounds(ground.lattice) }
        return Job(plan, bad, loose, apart(areas))
    }

    /** The [areas], with those that meet made one. */
    private fun apart(areas: MutableList<Window>): List<Window> {
        var i = 0
        while (i < areas.size) {
            val other = (i + 1 until areas.size).firstOrNull { areas[it].meets(areas[i], 0) }
            if (other == null) {
                i++
            } else {
                areas[i] = areas[i].merged(areas.removeAt(other))
                i = 0
            }
        }
        return areas
    }

    /** Drops the ways of a net that others are in the way of still, and looks for new ones. */
    private fun Worker.renew(job: Job, pressure: Pressure): Result {
        val plan = job.plan
        val kept = plan.links.filter { it !in job.loose }
        job.loose.forEach(stamps::take)
        for (link in kept) for (area in job.areas) stamps.take(link, area)
        val bad = job.bad.filter { dearer(it) }
        for (link in bad) link.missing.clashes++
        plan.drop(bad)
        var failed = 0
        val groups = plan.groups(plan.links)
        for (missing in plan.missing) {
            if (missing.isShut || groups.of(missing.from) == groups.of(missing.to)) continue
            val link = route(plan, missing, groups, pressure)
            if (link == null) {
                failed++
            } else {
                plan.links += link
                groups.add(link)
            }
        }
        val before = kept.toHashSet()
        for (link in plan.links) if (link !in before) stamps.put(link)
        for (link in kept) for (area in job.areas) stamps.put(link, area)
        return Result(bad.size, failed)
    }

    /** Makes the places dearer where [link] is in the way of others, and tells whether there are any. */
    private fun Worker.dearer(link: Link): Boolean {
        var isAny = false
        stamps.forEachClash(link) { layer, at ->
            isAny = true
            val history = ground.history[layer]
            history[at] = minOf(history[at] + HISTORY_STEP, MOST_HISTORY).toShort()
        }
        return isAny
    }

    private fun Worker.route(plan: NetPlan, missing: Missing, groups: Groups, pressure: Pressure): Link? {
        val window = missing.box.inflated(missing.margin, whole)
        // From the smaller side, as all places of a side are looked at.
        val ends = listOf(missing.from, missing.to).map(groups::of).sortedBy { countOf(plan, groups, it) }
        val vias = plan.links.flatMap { viasOf(it) }
        var sizes: SizeClass? = plan.sizes.narrow?.takeIf { missing.clashes >= WIDE_TRIES } ?: plan.sizes
        while (sizes != null) {
            val isNarrow = sizes !== plan.sizes
            val sources = placesOf(plan, groups, ends[0], isNarrow)
            val targets = placesOf(plan, groups, ends[1], isNarrow)
            val way = search.find(Errand(plan.number, sizes, window, sources, targets, vias, pressure))
            if (way != null) {
                val from = pieceAt(plan, groups, ends[0], way.first(), isNarrow)
                val to = pieceAt(plan, groups, ends[1], way.last(), isNarrow)
                val leads = plan.parts.getOrNull(from)?.leads?.get(way.first()) to plan.parts.getOrNull(to)?.leads?.get(way.last())
                return Link(plan.newLinkNumber(), sizes, way, from, to, leads, missing).also { it.stamp = stamps.of(way, sizes, leads) }
            }
            sizes = sizes.narrow
        }
        val isWhole = window.width == whole.width && window.height == whole.height
        if (isWhole) missing.isShut = !pressure.isHard else missing.margin *= 2
        return null
    }

    private fun countOf(plan: NetPlan, groups: Groups, group: Int): Int =
        plan.parts.indices.sumOf { if (groups.of(it) == group) plan.parts[it].count else 0 } +
            plan.links.sumOf { if (groups.of(plan.parts.size + it.number) == group) it.places.size else 0 }

    private fun placesOf(plan: NetPlan, groups: Groups, group: Int, isNarrow: Boolean): List<Runs> {
        val parts = plan.parts.filterIndexed { i, _ -> groups.of(i) == group }
        val links = plan.links.filter { groups.of(plan.parts.size + it.number) == group }
        if (parts.size == 1 && links.isEmpty()) return parts[0].placesFor(isNarrow)
        val all = List(ground.lattice.layers) { Runs() }
        for (part in parts) part.placesFor(isNarrow).forEachIndexed { layer, runs -> runs.forEach { y, from, to -> all[layer].add(y, from, to) } }
        for (link in links) {
            for (place in link.places) {
                val at = place % ground.lattice.size
                val x = at % ground.lattice.width
                all[place / ground.lattice.size].add(at / ground.lattice.width, x, x)
            }
        }
        return all
    }

    /** The piece of [group] that the place is on: a link where there is one, or else a part. */
    private fun pieceAt(plan: NetPlan, groups: Groups, group: Int, place: Int, isNarrow: Boolean): Int {
        val layer = place / ground.lattice.size
        val at = place % ground.lattice.size
        val x = at % ground.lattice.width
        val y = at / ground.lattice.width
        plan.parts.forEachIndexed { i, part ->
            if (groups.of(i) != group) return@forEachIndexed
            part.placesFor(isNarrow)[layer].forEach { row, from, to -> if (row == y && x in from..to) return i }
        }
        val link = plan.links.first { groups.of(plan.parts.size + it.number) == group && place in it.places }
        return plan.parts.size + link.number
    }

    private fun viasOf(link: Link): List<Int> = (1 until link.places.size)
        .filter { link.places[it] / ground.lattice.size != link.places[it - 1] / ground.lattice.size }
        .map { link.places[it] % ground.lattice.size }

    private companion object {
        val MOST_ROUNDS = Tuning["rounds", 60.0].toInt()

        /** For how many rounds things may get no better. */
        val PATIENCE = Tuning["pat", 12.0].toInt()
        const val FIRST_PRESSURE = 6.0
        val GROWTH = Tuning["growth", 1.5]
        val MOST_PRESSURE = Tuning["most", 4000.0]
        val HISTORY_STEP = Tuning["hist", 50.0].toInt()
        val MOST_HISTORY = Tuning["mosth", 4000.0].toInt()

        /** After so many clashes a net makes do with narrow tracks. */
        const val WIDE_TRIES = 4
    }
}
