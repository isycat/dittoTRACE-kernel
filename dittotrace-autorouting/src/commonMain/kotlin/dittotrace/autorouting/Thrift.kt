package dittotrace.autorouting

import dittotrace.work.StopSign
import dittotrace.work.mapInParallel
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.fetchAndIncrement
import kotlin.concurrent.atomics.fetchAndUpdate

/**
 * Saves vias and length once all nets have their ways: these came to be while many were in each other's way, so there are often better
 * ones now. A net is only laid anew where that costs less, those that have to make way for it included.
 */
internal class Thrift(
    private val ground: Ground,
    private val costs: Costs,
    private val plans: List<NetPlan>,
    private val workers: List<NetRouter>,
    private val stop: StopSign,
    /** Whether there is so much to look at that good ways have to do where the best ones would take long. */
    private val isLarge: Boolean,
    private val glimpses: Glimpses? = null,
) {
    private val look = if (isLarge) Pressure.Look.BETTER else Pressure.Look.BEST
    private val hard = Pressure(0, isHard = true, look = look)

    /** What places cost before any routes were in each other's way. */
    private val firstHistory = ground.history.map { it.copyOf() }

    private val main = Lane(ground, plans, workers[0])
    private val pushing = Pushing(main, costs, isLarge)

    /** Where several changes are tried at the same time, once it comes to that. */
    private var lanes: Lanes? = null

    /** Lays what is open still, and nets anew that can do with less where they are in nobody's way. Gives what all cost then. */
    fun start(): Long {
        firstHistory.forEachIndexed { i, map -> map.copyInto(ground.history[i]) }
        for (share in PRICES) joinOpen(costs.via * share / Pressure.WHOLE)
        saveAlone()
        return state()
    }

    /** Lays nets anew that can do with less where others have to make way for them. */
    fun push() {
        // Where many of these find no room there is none to spare.
        val open = plans.count { it.isOpen }
        if (open * FEW > plans.size) return
        lanes = Lanes(main, workers)
        saveTogether(costly(), PRICES)
        // Where all is shuffled after this that comes to as little without it, and sooner.
        if (!costs.isStraight) saveMore()
        lanes = null
    }

    /** Lays all anew that is in an area at once, in many places. */
    fun shuffle() {
        if (plans.count { it.isOpen } * FEW > plans.size) return
        Shuffling(Lanes(main, workers), costs, stop, glimpses).run()
    }

    /**
     * Where nothing can be saved by a single net any more, some may cost a little more for a while, as others can then save more than that.
     * It ends with the best that was come to.
     */
    private fun saveMore() {
        var best = plans.map { it.links.toList() }
        var least = state()
        for (round in 0 until MOST_LOOSENINGS) {
            saveTogether(costly().asReversed(), LOOSE_PRICES, mayLose = costs.via.toLong() / 2)
            saveTogether(costly(), if (round % 2 == 0) PRICES else OTHER_PRICES)
            for (share in PRICES) joinOpen(costs.via * share / Pressure.WHOLE)
            val now = state()
            if (now >= least) break
            least = now
            best = plans.map { it.links.toList() }
        }
        plans.forEachIndexed { i, plan ->
            if (plan.links == best[i]) return@forEachIndexed
            main.change(i, best[i])
            lanes?.follow(listOf(i))
        }
    }

    /** What all nets cost, where one that is open costs more than anything. */
    private fun state(): Long = plans.sumOf { if (it.isOpen) OPEN else workers[0].costOf(it, it.links) }

    /**
     * Lays each of [all] anew where that saves something though others have to make way for it, with each of these [shares] as price. Each
     * time it [mayLose] less than so much instead.
     */
    private fun saveTogether(all: List<NetPlan>, shares: IntArray, mayLose: Long = 0) {
        for (share in shares) {
            val pressure = Pressure(costs.via * share / Pressure.WHOLE, isHard = false, look = look)
            forEachOffer(all, pressure) { offers -> pushAll(offers, mayLose) }
            saveAlone()
        }
    }

    /** Lays what is open still where others can make way for it, each place of theirs at a [price]. */
    private fun joinOpen(price: Int) {
        plans.forEachIndexed { i, plan ->
            if (stop.isUp() || !plan.isOpen) return@forEachIndexed
            val number = plan.newLinkNumbers(plan.missing.size)
            val news = workers[0].laid(plan, plan.links, number, Pressure(price, isHard = false, look = look)) ?: return@forEachIndexed
            pushing.push(Offer(i, plan.links.toList(), plan.links + news), isNeeded = true)?.let {
                lanes?.follow(it.plans.map(plans::indexOf))
            }
        }
    }

    private val NetPlan.isOpen: Boolean get() = groups(links).let { groups -> missing.any { groups.of(it.from) != groups.of(it.to) } }

    /** The nets that may do with less: on large boards only those with vias or narrower tracks, as there are too many. Those that cost little come first, as they give way easily. */
    private fun costly(): List<NetPlan> = plans.filter { plan ->
        plan.isMovable &&
            (!isLarge || plan.parts.any { it.isHint } || plan.links.any { it.sizes !== plan.sizes || workers[0].viasOf(it).isNotEmpty() })
    }.sortedBy { workers[0].costOf(it, it.links) }

    /** Lays nets anew that can do with less, one after another, where they are in nobody's way. */
    fun saveAlone() {
        for (round in 0 until if (isLarge) FEW_ROUNDS else MOST_ROUNDS) {
            var isAny = false
            val all = costly().let { if (round % 2 == 1) it.reversed() else it }
            forEachOffer(all, hard) { offers ->
                for (offer in offers) {
                    if (!pushing.Changes().isTaken(offer)) continue
                    isAny = true
                    lanes?.follow(listOf(offer.number))
                }
            }
            if (!isAny || stop.isUp()) return
        }
    }

    /**
     * [all] in batches of nets that are looked at at the same time. On large boards these are nets that are about as long as each other, so
     * that no thread waits for another one.
     */
    private fun inBatches(all: List<NetPlan>): List<List<NetPlan>> {
        val sorted = if (isLarge) all.sortedByDescending { plan -> plan.missing.sumOf { it.box.width + it.box.height } } else all
        return sorted.chunked(BATCH)
    }

    /**
     * Calls [action] with something cheaper for those of [all] where there is anything, for one batch after another. All of a batch are
     * looked for at the same time.
     */
    @OptIn(ExperimentalAtomicApi::class)
    private fun forEachOffer(all: List<NetPlan>, pressure: Pressure, action: (List<Offer>) -> Unit) {
        for (batch in inBatches(all)) {
            if (stop.isUp()) return
            val numbers = batch.map { it.newLinkNumbers(it.missing.size) }
            val offers = mapInParallel(batch.size, workers) { worker, i ->
                listOfNotNull(worker.cheaper(batch[i], plans.indexOf(batch[i]), numbers[i], pressure))
            }
            action(offers.flatten())
            glimpses?.showIfDue()
        }
    }

    /**
     * Pushes [offers] one after another, each of which may lose less than [mayLose]. Most of them come to nothing, so all are tried at the
     * same time, and those after one that did change something once more.
     */
    @OptIn(ExperimentalAtomicApi::class)
    private fun pushAll(offers: List<Offer>, mayLose: Long) {
        val lanes = checkNotNull(lanes)
        lanes.followMargins()
        var left = offers
        while (left.isNotEmpty() && !stop.isUp()) {
            val tried = arrayOfNulls<Try>(left.size)
            val first = AtomicInt(left.size)
            lanes.forEachInParallel(left.size) { lane, i ->
                // Nothing is known of those after one that changes something.
                if (i < first.load()) tried[i] = tried(lane, left[i], mayLose)?.also { first.fetchAndUpdate { old -> minOf(old, i) } }
            }
            val number = tried.indexOfFirst { it != null }
            if (number < 0) break
            val change = checkNotNull(tried[number])
            for ((changed, links) in change.links) main.change(changed, links)
            change.looks.forEach { (i, looks) -> plans[i].lookAsFarAs(looks) }
            lanes.follow(change.links.keys)
            lanes.followMargins()
            left = left.drop(number + 1)
        }
    }

    /** What came of an offer: the nets with new [links], and those that have to look farther for ways, which have these [looks]. */
    private class Try(val links: Map<Int, List<Link>>, val looks: Map<Int, List<Int>>)

    /** Tries [offer] in [lane], which is as it was then, or gives null where nothing comes of it. */
    private fun tried(lane: Lane, offer: Offer, mayLose: Long): Try? {
        val before = lane.plans.map { it.looks }
        val changes = Pushing(lane, costs, isLarge).push(offer, mayLose = mayLose)
        val links = changes?.plans.orEmpty().associate { plan -> lane.plans.indexOf(plan) to plan.links.toList() }
        changes?.takeBack()
        val looks = lane.plans.withIndex().filter { (i, plan) -> plan.looks != before[i] }.associate { (i, plan) -> i to plan.looks }
        for (i in looks.keys) lane.plans[i].lookAsFarAs(before[i])
        return if (links.isEmpty() && looks.isEmpty()) null else Try(links, looks)
    }

    private companion object {
        /** What a place that another net has costs in each round, in percent of a via. */
        val PRICES = intArrayOf(10, 20)
        val OTHER_PRICES = intArrayOf(5, 15, 30)
        val LOOSE_PRICES = intArrayOf(15)

        /** How often some may cost more for a while, as long as that saves anything in the end. */
        const val MOST_LOOSENINGS = 3

        const val OPEN = 1L shl 40

        /** One in so many nets may be open still. Where it is more there is no room to spare. */
        const val FEW = 10

        /** How often all nets are looked at again while that saves anything. */
        const val MOST_ROUNDS = 3
        const val FEW_ROUNDS = 2

        /** How many nets are looked at at the same time, whatever the number of threads. */
        const val BATCH = 16
    }
}
