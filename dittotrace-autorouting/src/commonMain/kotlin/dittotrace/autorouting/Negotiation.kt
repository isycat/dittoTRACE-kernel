package dittotrace.autorouting

import dittotrace.work.StopSign
import dittotrace.work.mapInParallel
import dittotrace.work.threadCount
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.fetchAndIncrement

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
) {
    /** What came of a round. */
    private class Round(val clashes: Int, val open: Int)

    private class Worker(val search: PathSearch, val stamps: Stamps)

    /** What was found for a job: the links that go, those that come, and where others were in the way of the ones that go. */
    private class Result(val plan: NetPlan, val gone: Set<Link>, val news: List<Link>, val clashes: List<Pair<Int, Int>>, val bad: Int, val failed: Int)

    /**
     * What is to be done for one net in one [area] in a round: its links there that are in the way of others, and what is to be joined. What
     * a net needs in places far from each other makes several jobs, so that a large net does not keep all others waiting.
     */
    private inner class Job(val plan: NetPlan, val bad: List<Link>, val missing: List<Missing>, val area: Window) {
        val extent: Int = area.width + area.height

        /** The number for the first new link. The next ones are for the others. */
        var firstNumber: Int = 0

        fun meets(other: Job): Boolean = other.area.meets(area, gap)
    }

    private val whole = ground.lattice.whole

    /** How far apart areas are so that what is laid in one does not matter in the other. */
    private val gap = (distances.largest / ground.lattice.pitch).toInt() + 2
    private val stamps = Stamps(ground, distances)
    private val workers = List(threadCount) { Worker(PathSearch(ground, costs), Stamps(ground, distances)) }

    private val busy = java.util.concurrent.atomic.AtomicLong()

    fun run() {
        var best = Int.MAX_VALUE
        var lastGain = 0
        var t0 = kotlin.time.TimeSource.Monotonic.markNow()
        var present = FIRST_PRESSURE
        for (number in 0 until MOST_ROUNDS) {
            val round = round(Pressure(present.toInt(), isHard = false))
            println("  round $number clashes ${round.clashes} open ${round.open} ${t0.elapsedNow().inWholeMilliseconds} visited ${workers.sumOf { it.search.visitedAll } / 1000}k"); t0 = kotlin.time.TimeSource.Monotonic.markNow()
            if (round.clashes == 0 && round.open == 0 && number > 0) break
            if (number > 0 && round.clashes < best) {
                best = round.clashes
                lastGain = number
            }
            if (number - lastGain > PATIENCE || stop.isUp()) break
            present = minOf(present * GROWTH, MOST_PRESSURE)
        }
        round(Pressure(0, isHard = true))
    }

    /** Finds the way for each net alone that takes the least of the others with it, where each of those costs [price]. */
    fun force(price: Int) {
        round(Pressure(price, isHard = false))
    }

    @OptIn(ExperimentalAtomicApi::class)
    private fun round(pressure: Pressure): Round {
        val jobs = mapInParallel(plans.size) { i -> jobsFor(plans[i]) }.flatten().sortedWith(compareBy({ it.extent }, { it.plan.number }))
        for (job in jobs) job.firstNumber = job.plan.newLinkNumbers(job.missing.size)
        var clashes = 0
        var failed = 0
        val nn = { System.nanoTime() }
        var a = nn(); val bs = batches(jobs); val tb = nn() - a; var tp = 0L; var ts = 0L; busy.set(0); val slow = ArrayList<Long>()
        for (batch in bs) {
            a = nn()
            // Where some are on top of each other still, only the first of them gets laid.
            if (stop.isUp()) break
            // All of them see the maps as they are now, so that it does not matter which one is done first.
            val next = AtomicInt(0)
            val results = mapInParallel(batch.size, { workers[next.fetchAndIncrement()] }) { worker, i ->
                val q = nn(); worker.renewed(batch[i], pressure).also { busy.addAndGet(nn() - q) }
            }
            tp += nn() - a; slow += (nn() - a) / 1000000; a = nn()
            results.forEach(::settle)
            ts += nn() - a
            clashes += results.sumOf { it.bad }
            failed += results.sumOf { it.failed }
        }
        println("   batches ${bs.size} jobs ${jobs.size} batching ${tb / 1000000} parallel ${tp / 1000000} busy ${busy.get() / 1000000} settle ${ts / 1000000} slowest ${slow.sortedDescending().take(6)}")
        return Round(clashes, failed)
    }

    /**
     * The [jobs] in the order they come in, but so that no two of a batch are in each other's way: both would give way at once and meet
     * again elsewhere.
     */
    private fun batches(jobs: List<Job>): List<List<Job>> {
        val foes = mapInParallel(jobs.size) { i -> (0 until i).filter { jobs[i].isAtOddsWith(jobs[it]) }.toIntArray() }
        val batches = ArrayList<ArrayList<Job>>()
        val numbers = IntArray(jobs.size)
        for (i in jobs.indices) {
            val first = foes[i].maxOfOrNull { numbers[it] + 1 } ?: 0
            numbers[i] = (first until batches.size).firstOrNull { batches[it].size < BATCH } ?: batches.size
            if (numbers[i] == batches.size) batches += ArrayList<Job>()
            batches[numbers[i]] += jobs[i]
        }
        return batches
    }

    private fun Job.isAtOddsWith(other: Job): Boolean =
        plan !== other.plan && meets(other) && bad.any { mine -> other.bad.any { mine.isOnPlaceOf(it) || it.isOnPlaceOf(mine) } }

    private fun Link.isOnPlaceOf(other: Link): Boolean = bounds.meets(other.bounds, gap) && stamps.isOnPlaceOf(this, other)

    private fun jobsFor(plan: NetPlan): List<Job> {
        val bad = plan.links.filter { stamps.isInTheWay(it, plan.links) }
        val loose = plan.hangingOn(bad)
        val groups = plan.groups(plan.links.filter { it !in loose })
        val open = plan.missing.filter { !it.isShut && groups.of(it.from) != groups.of(it.to) }
        val areas = apart(open.map { it.box.inflated(it.margin, whole) } + loose.map { it.bounds })
        return areas.map { area ->
            Job(plan, bad.filter { it.bounds.meets(area, 0) }, open.filter { it.box.meets(area, 0) }, area)
        }
    }

    /** The areas of [all], with those that meet made one. */
    private fun apart(all: List<Window>): List<Window> {
        val areas = ArrayList<Window>()
        for (area in all) {
            var grown = area
            while (true) {
                val other = areas.indexOfFirst { it.meets(grown, 0) }
                if (other < 0) break
                grown = grown.merged(areas.removeAt(other))
            }
            areas += grown
        }
        return areas
    }

    /** Looks for new ways for a net where others are in the way of it still. Changes nothing that others see. */
    private fun Worker.renewed(job: Job, pressure: Pressure): Result {
        val plan = job.plan
        val clashes = ArrayList<Pair<Int, Int>>()
        val bad = job.bad.filter { link ->
            val count = clashes.size
            stamps.forEachClash(link, plan.links) { layer, at -> clashes += layer to at }
            clashes.size > count
        }
        for (link in bad) link.missing.clashes++
        val gone = plan.hangingOn(bad)
        val state = State(plan, plan.links.filterTo(ArrayList()) { it !in gone })
        val news = ArrayList<Link>()
        var failed = 0
        for ((i, missing) in job.missing.withIndex()) {
            if (missing.isShut || state.groups.of(missing.from) == state.groups.of(missing.to)) continue
            val link = route(state, missing, job.firstNumber + i, pressure)
            if (link == null) failed++ else news += link.also(state::add)
        }
        return Result(plan, gone, news, clashes, bad.size, failed)
    }

    /** The links of [plan] as a job sees them. */
    private class State(val plan: NetPlan, val links: MutableList<Link>) {
        val groups = plan.groups(links)

        fun linksOf(group: Int): List<Link> = links.filter { groups.of(plan.parts.size + it.number) == group }

        fun add(link: Link) {
            links += link
            groups.add(link)
        }
    }

    /** Puts what was found on the maps. */
    private fun settle(result: Result) {
        result.gone.forEach(stamps::take)
        result.plan.replace(result.gone, result.news).forEach(stamps::put)
        for ((layer, at) in result.clashes) {
            val history = ground.history[layer]
            history[at] = minOf(history[at] + HISTORY_STEP, MOST_HISTORY).toShort()
        }
    }

    private fun Worker.route(state: State, missing: Missing, number: Int, pressure: Pressure): Link? {
        val plan = state.plan
        val groups = state.groups
        val window = missing.box.inflated(missing.margin, whole)
        // From the smaller side, as all places of a side are looked at.
        val ends = listOf(missing.from, missing.to).map(groups::of).sortedBy { countOf(state, it) }
        val work = OwnWork(state.links.flatMap { viasOf(it) }, plan.links)
        var sizes: SizeClass? = plan.sizes.narrow?.takeIf { missing.clashes >= WIDE_TRIES } ?: plan.sizes
        var isAtEdge = false
        while (sizes != null) {
            val isNarrow = sizes !== plan.sizes
            val places = placesOf(state, ends[0], isNarrow) to placesOf(state, ends[1], isNarrow)
            val way = search.find(Errand(plan.number, sizes, window, places, work, pressure))
            if (way != null) {
                val from = pieceAt(state, ends[0], way.first(), isNarrow)
                val to = pieceAt(state, ends[1], way.last(), isNarrow)
                val leads = plan.parts.getOrNull(from)?.leads?.get(way.first()) to plan.parts.getOrNull(to)?.leads?.get(way.last())
                return Link(number, sizes, way, Ends(from, to, leads), missing, ground.lattice).also {
                    it.stamp = stamps.of(way, sizes, leads)
                }
            }
            isAtEdge = isAtEdge || search.isAtEdge
            sizes = sizes.narrow
        }
        val isWhole = !isAtEdge || (window.width == whole.width && window.height == whole.height)
        if (isWhole) missing.isShut = !pressure.isHard else missing.margin *= 2
        return null
    }

    private fun countOf(state: State, group: Int): Int =
        state.plan.parts.indices.sumOf { if (state.groups.of(it) == group) state.plan.parts[it].count else 0 } +
            state.linksOf(group).sumOf { it.places.size }

    private fun placesOf(state: State, group: Int, isNarrow: Boolean): List<Runs> {
        val parts = state.plan.parts.filterIndexed { i, _ -> state.groups.of(i) == group }
        val links = state.linksOf(group)
        if (parts.size == 1 && links.isEmpty()) return parts[0].placesFor(isNarrow)
        val all = List(ground.lattice.layers) { Runs() }
        for (part in parts) {
            part.placesFor(isNarrow).forEachIndexed { layer, runs ->
                runs.forEach { y, from, to -> all[layer].add(y, from, to) }
            }
        }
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
    private fun pieceAt(state: State, group: Int, place: Int, isNarrow: Boolean): Int {
        val layer = place / ground.lattice.size
        val at = place % ground.lattice.size
        val x = at % ground.lattice.width
        val y = at / ground.lattice.width
        state.plan.parts.forEachIndexed { i, part ->
            if (state.groups.of(i) != group) return@forEachIndexed
            part.placesFor(isNarrow)[layer].forEach { row, from, to -> if (row == y && x in from..to) return i }
        }
        val link = state.linksOf(group).first { place in it.places }
        return state.plan.parts.size + link.number
    }

    private fun viasOf(link: Link): List<Int> = (1 until link.places.size)
        .filter { link.places[it] / ground.lattice.size != link.places[it - 1] / ground.lattice.size }
        .map { link.places[it] % ground.lattice.size }

    private companion object {
        /** How many nets look for their ways at the same time, whatever the number of threads. */
        const val BATCH = 16
        const val MOST_ROUNDS = 60

        /** For how many rounds things may get no better. */
        const val PATIENCE = 12
        const val FIRST_PRESSURE = 6.0
        const val GROWTH = 1.5
        const val MOST_PRESSURE = 600.0
        const val HISTORY_STEP = 50
        const val MOST_HISTORY = 4000

        /** After so many clashes a net makes do with narrow tracks. */
        const val WIDE_TRIES = 4
    }
}
