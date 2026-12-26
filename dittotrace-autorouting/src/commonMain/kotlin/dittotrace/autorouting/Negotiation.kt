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
    private val bench: (Int) -> String,
    private val report: (Round) -> Unit,
) {
    /** What came of a round. */
    class Round(val number: Int, val clashes: Int, val open: Int)

    private class Worker(val search: PathSearch, val stamps: Stamps)

    private class Result(val clashes: Int, val routed: Int, val failed: Int)

    private val whole = ground.lattice.whole
    private val gap = (distances.largest / ground.lattice.pitch).toInt() + 2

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
            if (number - lastGain > PATIENCE) break
            present = minOf(present * GROWTH, MOST_PRESSURE)
        }
        round(MOST_ROUNDS, Pressure(0, isHard = true))
    }

    private fun round(number: Int, pressure: Pressure): Round {
        val order = plans.sortedWith(compareBy({ it.window(whole).let { w -> w.width + w.height } }, { it.number }))
        val windows = order.map { it.window(whole) }
        val needs = List(order.size) { i -> (0 until i).filter { windows[i].meets(windows[it], gap) }.toIntArray() }
        val results = mapInParallel(order.size, needs, { Worker(PathSearch(ground, costs), Stamps(ground, distances)) }) { worker, i, _ ->
            stop.check()
            worker.renew(order[i], pressure, number)
        }
        return Round(number, results.sumOf { it.clashes }, results.sumOf { it.failed }).also(report)
    }

    /** Drops the ways of [plan] that others are in the way of, and looks for new ones. */
    private fun Worker.renew(plan: NetPlan, pressure: Pressure, number: Int): Result {
        for (link in plan.links) stamps.take(link)
        val bad = HashSet<Link>()
        for (link in plan.links) {
            stamps.forEachClash(link) { layer, at ->
                if (bad.add(link) && Tuning["dbg", 999.0] <= number) println("   DBG $number net ${plan.net} (${bench(plan.net)}) at ${ground.lattice.at(at)} layer $layer class ${link.sizes.number} with " + if (layer == ground.lattice.layers) "" else plans.filter { it !== plan }.flatMap { o -> o.links.filter { l -> var h = false; l.stamp[link.sizes.number * (ground.lattice.layers + 1) + layer].forEach { y, f, t -> if (y == at / ground.lattice.width && at % ground.lattice.width in f..t) h = true }; h }.map { l -> bench(o.net) + " class ${l.sizes.number} " + listOf(l.places.first(), l.places.last()).map { ground.lattice.at(it % ground.lattice.size) } + l.places.map { it / ground.lattice.size }.distinct() + l.leads.toList().map { it.toString() } } })
                val history = ground.history[layer]
                history[at] = minOf(history[at] + HISTORY_STEP, MOST_HISTORY).toShort()
            }
        }
        for (link in bad) link.missing.clashes++
        plan.drop { it in bad }
        var routed = 0
        var failed = 0
        val groups = plan.groups()
        for (missing in plan.missing) {
            if (missing.isShut || groups.of(missing.from) == groups.of(missing.to)) continue
            val link = route(plan, missing, groups, pressure)
            if (link == null) {
                failed++
            } else {
                routed++
                plan.links += link
                groups.add(link)
            }
        }
        for (link in plan.links) stamps.put(link)
        return Result(bad.size, routed, failed)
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
        val PATIENCE = Tuning["patience", 12.0].toInt()
        val FIRST_PRESSURE = Tuning["first", 6.0]
        val GROWTH = Tuning["growth", 1.5]
        val MOST_PRESSURE = Tuning["most", 4000.0]
        val HISTORY_STEP = Tuning["hist", 15.0].toInt()

        /** After so many clashes a net makes do with narrow tracks. */
        val WIDE_TRIES = Tuning["wide", 4.0].toInt()
        const val MOST_HISTORY = 4000
    }
}
