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
    private val pace: Pace = Pace.HASTY,
    val glimpses: Glimpses? = null,
) {
    /** What came of a round. */
    private class Round(val clashes: Int, val open: Int)

    /** What was found for a job: the links that go, those that come, and where others were in the way of the ones that go. */
    private class Result(
        val plan: NetPlan,
        val gone: Set<Link>,
        val news: List<Link>,
        val clashes: List<Pair<Int, Int>>,
        val bad: Int,
        val failed: Int,
    )

    /**
     * What is to be done for one net in one [area] in a round: its links there that are in the way of others, and what is to be joined.
     * What a net needs in places far from each other makes several jobs, so that a large net does not keep all others waiting.
     */
    private inner class Job(
        val plan: NetPlan,
        val bad: List<Link>,
        val missing: List<Missing>,
        val area: Window,
        /** Where only pieces of the one bad link are laid anew, the indices of the places of each, in order. */
        val pieces: List<IntRange> = emptyList(),
    ) {
        val extent: Int = area.width + area.height

        /** The number for the first new link. The next ones are for the others. */
        var firstNumber: Int = 0

        fun meets(other: Job): Boolean = other.area.meets(area, gap)
    }

    private val whole = ground.lattice.whole

    private val stamps = Stamps(ground, distances)

    /** For each plan whether nothing was to be done for it in the last round, and where something changed since that was found out. */
    private val isDone = BooleanArray(plans.size)
    private val changed = ArrayList<Window>()
    private val workers = List(threadCount) { NetRouter(ground, costs, distances) }
    private val gap get() = workers[0].gap

    /** Whether there is so much to do that time matters more than the last few vias. */
    private val isLarge = plans.sumOf { it.missing.size } > LARGE

    private val thrift = Thrift(ground, costs, plans, workers, stop, isLarge, glimpses)

    /** Finds ways for all, and gives what they cost, where one that is open costs more than anything. */
    fun start(): Long {
        negotiate(if (isLarge || pace == Pace.HASTY) QUICK_GROWTH else SLOW_GROWTH)
        round(Pressure(0, isHard = true))
        return if (pace == Pace.HASTY) 0 else thrift.start()
    }

    /** Makes them better, if there is time for that. */
    fun finish() {
        if (pace != Pace.THRIFTY || isLarge) return
        thrift.push()
        if (!costs.isStraight) return
        // Now that there are few vias it matters more that ways are straight.
        val straighter = costs.withDearBends(DEARER_BENDS)
        Thrift(ground, straighter, plans, workers.map { it.with(straighter) }, stop, isLarge, glimpses).shuffle()
    }

    /** How many links are laid anew without any gain before it gives up. */
    private val mostInVain = if (pace != Pace.HASTY) Int.MAX_VALUE else MOST_IN_VAIN + plans.size / 2
    private val leftOver = if (isLarge) MANY_LEFT_OVER else LEFT_OVER

    /** Goes on until no two are in each other's way or it gets no better, where that costs more by a factor of [growth] each time. */
    private fun negotiate(growth: Double) {
        var best = Int.MAX_VALUE
        var lastGain = 0
        var left = mostInVain
        var present = FIRST_PRESSURE
        for (number in 0 until MOST_ROUNDS) {
            val round = round(Pressure(present.toInt(), isHard = false))
            if (round.clashes == 0 && round.open == 0 && number > 0) break
            if (number > 0 && round.clashes < best) {
                best = round.clashes
                lastGain = number
                left = mostInVain
            }
            left -= round.clashes + round.open
            // Rounds are quick where little is left to do, so there can be many of them. But a few that are left on a large board are
            // quicker to repair later.
            val patience = if (best * leftOver < plans.size) SHORT_PATIENCE else LONG_PATIENCE
            if (left < 0 || number - lastGain > patience || stop.isUp()) break
            present = minOf(present * growth, MOST_PRESSURE)
            if (number >= FAVOURED_ROUNDS) shareMore()
        }
    }

    /** In the end those that pay little have to settle it with each other. */
    private fun shareMore() {
        for (plan in plans) plan.share = minOf(plan.share + SHARE_STEP, Pressure.WHOLE)
    }

    /** Finds the way for each net alone that takes the least of the others with it, where each of those costs [price]. */
    fun force(price: Int) {
        // Where there is no way near a joint it is looked for farther off, until all of the lattice was looked at.
        while (!stop.isUp() && round(Pressure(price, isHard = false)).open > 0) Unit
    }

    /** Whether there was nothing to do for the plan under [number] in the last round and there is not now, as only places [near] changed. */
    private fun isAsBefore(number: Int, near: List<Window>): Boolean =
        isDone[number] && near.size <= FEW && plans[number].links.none { link -> near.any { it.meets(link.bounds, gap) } }

    @OptIn(ExperimentalAtomicApi::class)
    private fun round(pressure: Pressure): Round {
        val near = changed.toList()
        val found = mapInParallel(plans.size) { i -> if (isAsBefore(i, near)) emptyList() else jobsFor(plans[i]) }
        found.forEachIndexed { i, jobs -> isDone[i] = jobs.isEmpty() }
        changed.clear()
        val jobs = found.flatten().sortedWith(compareBy({ it.extent }, { it.plan.number }))
        for (job in jobs) job.firstNumber = job.plan.newLinkNumbers(job.missing.size)
        var clashes = 0
        var failed = 0
        for (batch in batches(jobs)) {
            if (stop.isUp()) break
            // All of them see the maps as they are now, so that it does not matter which one is done first.
            val next = AtomicInt(0)
            val results = mapInParallel(batch.size, { workers[next.fetchAndIncrement()] }) { worker, i ->
                worker.renewed(batch[i], pressure)
            }
            settle(results)
            clashes += results.sumOf { it.bad }
            failed += results.sumOf { it.failed }
            glimpses?.showIfDue()
        }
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
        val pieces = bad.mapNotNull { link ->
            val all = piecesOf(link, plan) ?: return@mapNotNull null
            Job(plan, listOf(link), emptyList(), all.map { areaOf(link, it) }.reduce(Window::merged), all)
        }
        val mended = pieces.mapTo(HashSet()) { it.bad.first() }
        val whole = bad.filter { it !in mended }
        val loose = plan.hangingOn(whole)
        val groups = plan.groups(plan.links.filter { it !in loose })
        val open = plan.missing.filter { !it.isShut && groups.of(it.from) != groups.of(it.to) }
        val areas = apart(open.map { it.box.inflated(it.margin, this.whole) } + loose.map { it.bounds })
        return pieces.filter { it.bad.first() !in loose } + areas.map { area ->
            Job(plan, whole.filter { it.bounds.meets(area, 0) }, open.filter { it.box.meets(area, 0) }, area)
        }
    }

    /**
     * The pieces of [link], by the indices of its places, that are enough to lay anew to get it out of the way of others. Null where all
     * of it is laid anew: where it is short, and now and then in any case, as the whole way may have to be another one.
     */
    private fun piecesOf(link: Link, plan: NetPlan): List<IntRange>? {
        val last = link.places.lastIndex
        if (last < SHORT || (link.missing.clashes + plan.number) % WHOLE_CYCLE == 0) return null
        val pieces = ArrayList<IntRange>()
        stamps.forEachClash(link, plan.links) { i, _, _ ->
            val piece = maxOf(i - PIECE_MARGIN, 1)..minOf(i + PIECE_MARGIN, last - 1)
            // Between two pieces there has to be something for both to end on.
            if (pieces.isNotEmpty() && piece.first <= pieces.last().last + 1) {
                pieces += pieces.removeLast().first..piece.last
            } else {
                pieces += piece
            }
        }
        if (pieces.isEmpty() || pieces.any { (it.last - it.first) * 2 > last }) return null
        val gone = pieces.flatMapTo(HashSet()) { link.places.slice(it) }
        val number = plan.parts.size + link.number
        val isNeeded = plan.links.any { (it.from == number && it.places.first() in gone) || (it.to == number && it.places.last() in gone) }
        return if (isNeeded) null else pieces
    }

    private fun areaOf(link: Link, piece: IntRange): Window =
        link.boundsOf(piece, ground.lattice).let { it.inflated(PIECE_MARGIN + (it.width + it.height) / PIECE_SHARE, whole) }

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

    /** Lays pieces of a link anew. The rest stays, and is what the new pieces start and end on. */
    private fun NetRouter.mended(job: Job, pressure: Pressure): Result {
        val link = job.bad.first()
        val clashes = ArrayList<Pair<Int, Int>>()
        val indices = ArrayList<Int>()
        stamps.forEachClash(link, job.plan.links) { i, layer, at ->
            clashes += layer to at
            indices += i
        }
        if (clashes.isEmpty()) return Result(job.plan, emptySet(), emptyList(), clashes, 0, 0)
        link.missing.clashes++
        var places = link.places
        // From the last to the first, so that the indices of those to come stay right.
        for ((i, piece) in job.pieces.withIndex().reversed()) {
            if (indices.none { it in piece }) continue
            val start = if (i == 0) 0 else job.pieces[i - 1].last + 1
            places = mended(job, places, start, piece, pressure) ?: continue
        }
        if (places === link.places) return Result(job.plan, emptySet(), emptyList(), clashes, 1, 0)
        val new = Link(link.number, link.sizes, places, Ends(link.from, link.to, link.leads), link.missing, ground.lattice)
        new.stamp = stamps.of(places, link.sizes, link.leads)
        if (costs.alone > 0) new.company = stamps.companyOf(new)
        return Result(job.plan, setOf(link), listOf(new), clashes, 1, 0)
    }

    /** [places] with another way instead of [piece], which leaves them after [start], or null where there is none. */
    private fun NetRouter.mended(job: Job, places: IntArray, start: Int, piece: IntRange, pressure: Pressure): IntArray? {
        val link = job.bad.first()
        val before = places.copyOfRange(start, piece.first)
        val after = places.copyOfRange(piece.last + 1, minOf(piece.last + 1 + PIECE_END, places.size))
        val window = areaOf(link, piece)
        val work = workIn(window, job.plan.links, viasOf(link))
        val ends = placesOf(before) to placesOf(after)
        val way = search.find(Errand(job.plan.number, link.sizes, window, ends, work, pressure.shared(job.plan.share))) ?: return null
        val rest = places.copyOfRange(piece.last + 1 + after.indexOf(way.last()) + 1, places.size)
        return places.copyOfRange(0, start + before.indexOf(way.first())) + way + rest
    }

    /** Looks for new ways for a net where others are in the way of it still. Changes nothing that others see. */
    private fun NetRouter.renewed(job: Job, pressure: Pressure): Result {
        if (job.pieces.isNotEmpty()) return mended(job, pressure)
        val plan = job.plan
        val clashes = ArrayList<Pair<Int, Int>>()
        val bad = job.bad.filter { link ->
            val count = clashes.size
            stamps.forEachClash(link, plan.links) { _, layer, at -> clashes += layer to at }
            clashes.size > count
        }
        for (link in bad) link.missing.clashes++
        val gone = plan.hangingOn(bad)
        val state = NetRouter.State(plan, plan.links.filterTo(ArrayList()) { it !in gone })
        val news = ArrayList<Link>()
        var failed = 0
        for ((i, missing) in job.missing.withIndex()) {
            if (missing.isShut || state.groups.of(missing.from) == state.groups.of(missing.to)) continue
            val link = route(state, missing, job.firstNumber + i, pressure)
            if (link == null) failed++ else news += link.also(state::add)
        }
        return Result(plan, gone, news, clashes, bad.size, failed)
    }

    /** Puts what was found on the maps. */
    private fun settle(results: List<Result>) {
        val news = results.flatMap { it.plan.replace(it.gone, it.news) }
        val gone = results.flatMap { it.gone }
        stamps.change(gone, news)
        for (link in gone + news) changed += link.bounds
        for (result in results) {
            for ((layer, at) in result.clashes) {
                val history = ground.history[layer]
                history[at] = minOf(history[at] + HISTORY_STEP, MOST_HISTORY).toShort()
            }
        }
    }

    private companion object {
        /** How many times as much bends cost in the end. With more than that there are more vias again. */
        const val DEARER_BENDS = 3

        /** Where more changed than so many places all is looked at, as that is as quick. */
        const val FEW = 200

        /** How many nets look for their ways at the same time, whatever the number of threads. */
        const val BATCH = 16
        const val MOST_ROUNDS = 200

        /** For how many rounds things may get no better, however quick they are. */
        const val LONG_PATIENCE = 40
        const val SHORT_PATIENCE = 8

        /** How many links are laid anew in vain where time matters more, and half as many as there are nets on top. */
        const val MOST_IN_VAIN = 200

        /** It is less patient where only one of so many nets is in the way of others. */
        const val LEFT_OVER = 100
        const val MANY_LEFT_OVER = 25
        const val FIRST_PRESSURE = 6.0

        /** How much dearer it gets in each round to be in the way of others. The slower, the better ways nets find, but it takes longer. */
        const val SLOW_GROWTH = 1.15
        const val QUICK_GROWTH = 1.5

        /** More missing joints than this make a large board. */
        const val LARGE = 500

        /** After so many rounds nets that pay only a share of what places cost pay more each time, by so many percent. */
        const val FAVOURED_ROUNDS = 12
        const val SHARE_STEP = 5
        const val MOST_PRESSURE = 600.0
        const val HISTORY_STEP = 50
        const val MOST_HISTORY = 4000

        /** Of so many times that a link is in the way of others, all of it is laid anew once, and else only a piece of it. */
        const val WHOLE_CYCLE = 3

        /** How many places before and after what is in the way are laid anew too, and how far around them a way is looked for. */
        const val PIECE_MARGIN = 12
        const val PIECE_END = 100

        /** Shorter links than this are laid anew as a whole. */
        const val SHORT = 60
        const val PIECE_SHARE = 4
    }
}
