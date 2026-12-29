package dittotrace.autorouting

import dittotrace.work.StopSign
import dittotrace.work.mapInParallel
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.fetchAndIncrement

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

    /** The nets whose tracks can not get longer for a via less are left as they are. */
    private val movable = plans.filter { it.share == Pressure.WHOLE }.toSet()
    private val stamps = workers[0].stamps
    private val gap = workers[0].gap

    /** Links of a net, and others that cost less. */
    private class Offer(val plan: NetPlan, val gone: List<Link>, val news: List<Link>)

    /** Lays what is open still, and nets anew that can do with less where they are in nobody's way. Gives what all cost then. */
    fun start(): Long {
        firstHistory.forEachIndexed { i, map -> map.copyInto(ground.history[i]) }
        for (share in PRICES) joinOpen(costs.via * share / Pressure.WHOLE)
        saveAlone()
        return state()
    }

    /** Lays nets anew that can do with less where others have to make way for them, and if there [isTime] all that is in an area at once. */
    fun push(isTime: Boolean) {
        // Where many of these find no room there is none to spare.
        val open = plans.count { it.isOpen }
        if (open * FEW > plans.size) return
        saveTogether(costly(), PRICES)
        saveMore()
        if (!isTime) return
        Shuffling(ground, costs, plans, workers[0], stop, glimpses).run()
        saveAlone()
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
            val gone = plan.links.toList()
            stamps.change(gone, plan.replace(gone.toSet(), best[i]))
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
            forEachOffer(all, pressure) { offer -> push(offer, mayLose = mayLose) }
            saveAlone()
        }
    }

    /** Lays what is open still where others can make way for it, each place of theirs at a [price]. */
    private fun joinOpen(price: Int) {
        for (plan in plans) {
            if (stop.isUp() || !plan.isOpen) continue
            val number = plan.newLinkNumbers(plan.missing.size)
            val news = workers[0].laid(plan, plan.links, number, Pressure(price, isHard = false, look = look)) ?: continue
            push(Offer(plan, plan.links.toList(), plan.links + news), isNeeded = true)
        }
    }

    private val NetPlan.isOpen: Boolean get() = groups(links).let { groups -> missing.any { groups.of(it.from) != groups.of(it.to) } }

    /** The nets that may do with less: on large boards only those with vias or narrower tracks, as there are too many. Those that cost little come first, as they give way easily. */
    private fun costly(): List<NetPlan> = plans.filter { plan ->
        plan in movable &&
            (!isLarge || plan.parts.any { it.isHint } || plan.links.any { it.sizes !== plan.sizes || workers[0].viasOf(it).isNotEmpty() })
    }.sortedBy { workers[0].costOf(it, it.links) }

    private fun saveAlone() {
        for (round in 0 until if (isLarge) FEW_ROUNDS else MOST_ROUNDS) {
            var isAny = false
            val all = costly().let { if (round % 2 == 1) it.reversed() else it }
            forEachOffer(all, hard) { offer -> if (Changes().isTaken(offer)) isAny = true }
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
     * Calls [action] with something cheaper for each of [all] where there is anything, one after another. Those of a batch are looked for at
     * the same time, so others may have changed since.
     */
    @OptIn(ExperimentalAtomicApi::class)
    private fun forEachOffer(all: List<NetPlan>, pressure: Pressure, action: (Offer) -> Unit) {
        for (batch in inBatches(all)) {
            if (stop.isUp()) return
            val next = AtomicInt(0)
            val numbers = batch.map { it.newLinkNumbers(it.missing.size) }
            val offers = mapInParallel(batch.size, { workers[next.fetchAndIncrement()] }) { worker, i ->
                listOfNotNull(worker.cheaper(batch[i], numbers[i], pressure))
            }
            offers.flatten().forEach(action)
            glimpses?.showIfDue()
        }
    }

    private fun NetRouter.cheaper(plan: NetPlan, number: Int, pressure: Pressure): Offer? {
        val before = plan.links.toList()
        val news = laid(plan, emptyList(), number, pressure) ?: return null
        return if (costOf(plan, news) < costOf(plan, before)) Offer(plan, before, news) else null
    }

    /** What was changed, so that it can be taken back. */
    private inner class Changes {
        private val before = LinkedHashMap<NetPlan, Pair<List<Link>, Long>>()

        /** How much more all of it costs than before. */
        val cost: Long get() = before.entries.sumOf { (plan, old) -> workers[0].costOf(plan, plan.links) - old.second }

        operator fun contains(plan: NetPlan): Boolean = plan in before

        fun make(plan: NetPlan, gone: Collection<Link>, news: List<Link>) {
            before.getOrPut(plan) { plan.links.toList() to workers[0].costOf(plan, plan.links) }
            stamps.change(gone.toList(), plan.replace(gone.toSet(), news))
        }

        fun takeBack() {
            for ((plan, old) in before) {
                val gone = plan.links.toList()
                stamps.change(gone, plan.replace(gone.toSet(), old.first))
            }
        }

        /** Makes the change that [offer] is, if nothing is in its way. */
        fun isTaken(offer: Offer): Boolean {
            if (offer.plan.links != offer.gone) return false
            make(offer.plan, offer.gone, offer.news)
            val isFree = offer.news.none { stamps.isInTheWay(it, offer.plan.links) }
            if (!isFree) takeBack()
            return isFree
        }
    }

    /**
     * Takes the [offer] and has those that are in its way go elsewhere, if that costs less in all, or less than it [mayLose] more, or
     * [isNeeded] whatever it costs.
     */
    private fun push(offer: Offer, isNeeded: Boolean = false, mayLose: Long = 0) {
        if (offer.plan.links != offer.gone) return
        val changes = Changes()
        changes.make(offer.plan, offer.gone, offer.news)
        val isDone = isCleared(offer.plan, offer.news, changes, isNeeded, if (isNeeded && !isLarge) DEPTH else 0)
        if (!isDone || (!isNeeded && changes.cost >= mayLose)) changes.takeBack()
    }

    /**
     * Whether all that is in the way of [news], which are links of [plan], could go elsewhere, for about what was saved so far where it
     * is not [isNeeded]. Where one finds no free way others make way for it in turn, up to so many times as [depth], but never one that was
     * moved before.
     */
    private fun isCleared(plan: NetPlan, news: List<Link>, changes: Changes, isNeeded: Boolean, depth: Int): Boolean {
        val hit = plans.filter { it !== plan && it.isHitBy(news) }
        return hit.all { isNeeded || it in movable } &&
            hit.all { makesWay(it, changes, isNeeded) || (depth > 0 && pushesOn(it, changes, depth)) } &&
            news.none { stamps.isInTheWay(it, plan.links) }
    }

    /** Lays the links of [plan] that others are in the way of where still others have to make way for them. */
    private fun pushesOn(plan: NetPlan, changes: Changes, depth: Int): Boolean {
        if (plan in changes) return false
        val gone = plan.hangingOn(plan.links.filter { stamps.isInTheWay(it, plan.links) })
        val pressure = Pressure(costs.via * PRICES.last() / Pressure.WHOLE, isHard = false, look = look)
        val kept = plan.links.filter { it !in gone }
        val news = workers[0].laid(plan, kept, plan.newLinkNumbers(plan.missing.size), pressure) ?: return false
        changes.make(plan, gone, news)
        return isCleared(plan, news, changes, isNeeded = true, depth - 1)
    }

    private fun NetPlan.isHitBy(news: List<Link>): Boolean =
        links.any { link -> news.any { it.bounds.meets(link.bounds, gap) } && stamps.isInTheWay(link, links) }

    /** Lays those links of [plan] anew that others are in the way of, or all of them where that is cheaper. */
    private fun makesWay(plan: NetPlan, changes: Changes, isNeeded: Boolean): Boolean {
        val bad = plan.links.filter { stamps.isInTheWay(it, plan.links) }
        if (bad.isEmpty()) return true
        val gone = plan.hangingOn(bad)
        val worker = workers[0]
        // It can often save a little once it has made way.
        val most = if (isNeeded) Long.MAX_VALUE else worker.costOf(plan, gone.toList()) - changes.cost + costs.via
        val kept = plan.links.filter { it !in gone }
        val news = worker.laid(plan, kept, plan.newLinkNumbers(plan.missing.size), hard, most) ?: return false
        changes.make(plan, gone, news)
        worker.cheaper(plan, plan.newLinkNumbers(plan.missing.size), hard)?.let { changes.make(plan, it.gone, it.news) }
        return true
    }

    private companion object {
        /** What a place that another net has costs in each round, in percent of a via. */
        val PRICES = intArrayOf(10, 20)
        val OTHER_PRICES = intArrayOf(5, 15, 30)
        val LOOSE_PRICES = intArrayOf(15)

        /** How often some may cost more for a while, as long as that saves anything in the end. */
        const val MOST_LOOSENINGS = 3

        /** How many nets in a row may have to make way for each other where one is open else. */
        const val DEPTH = 2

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
