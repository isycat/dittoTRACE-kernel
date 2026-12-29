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

    /** Lays what is open still, and nets anew that can do with less, where [isPushing] also those that others have to make way for. */
    fun run(isPushing: Boolean) {
        firstHistory.forEachIndexed { i, map -> map.copyInto(ground.history[i]) }
        for (share in PRICES) joinOpen(costs.via * share / Pressure.WHOLE)
        saveAlone()
        // Where many of these find no room there is none to spare.
        val open = plans.count { it.isOpen }
        if (!isPushing || open * FEW > plans.size) return
        for (share in PRICES) {
            val price = costs.via * share / Pressure.WHOLE
            forEachOffer(costly(), Pressure(price, isHard = false, look = look)) { offer -> push(offer) }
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

    /** The nets that may have more vias than they need, or narrower tracks. */
    private fun costly(): List<NetPlan> = plans.filter { plan ->
        plan in movable &&
            (plan.parts.any { it.isHint } || plan.links.any { it.sizes !== plan.sizes || workers[0].viasOf(it).isNotEmpty() })
    }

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
        }
    }

    private fun NetRouter.cheaper(plan: NetPlan, number: Int, pressure: Pressure): Offer? {
        val before = plan.links.toList()
        val news = laid(plan, emptyList(), number, pressure) ?: return null
        return if (costOf(plan, news) < costOf(plan, before)) Offer(plan, before, news) else null
    }

    /** What was changed, so that it can be taken back. */
    private inner class Changes {
        private val before = LinkedHashMap<NetPlan, List<Link>>()

        /** How much more all of it costs than before. */
        val cost: Long get() = before.entries.sumOf { (plan, links) ->
            workers[0].costOf(plan, plan.links) - workers[0].costOf(plan, links)
        }

        fun make(plan: NetPlan, gone: Collection<Link>, news: List<Link>) {
            before.getOrPut(plan) { plan.links.toList() }
            stamps.change(gone.toList(), plan.replace(gone.toSet(), news))
        }

        fun takeBack() {
            for ((plan, links) in before) {
                val gone = plan.links.toList()
                stamps.change(gone, plan.replace(gone.toSet(), links))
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

    /** Takes the [offer] and has those that are in its way go elsewhere, if that costs less in all or [isNeeded] whatever it costs. */
    private fun push(offer: Offer, isNeeded: Boolean = false) {
        if (offer.plan.links != offer.gone) return
        val changes = Changes()
        changes.make(offer.plan, offer.gone, offer.news)
        val hit = plans.filter { it !== offer.plan && it.isHitBy(offer.news) }
        val isDone = hit.all { (isNeeded || it in movable) && makesWay(it, changes) } &&
            offer.news.none { stamps.isInTheWay(it, offer.plan.links) }
        if (!isDone || (!isNeeded && changes.cost >= 0)) changes.takeBack()
    }

    private fun NetPlan.isHitBy(news: List<Link>): Boolean =
        links.any { link -> news.any { it.bounds.meets(link.bounds, gap) } && stamps.isInTheWay(link, links) }

    /** Lays those links of [plan] anew that others are in the way of, or all of them where that is cheaper. */
    private fun makesWay(plan: NetPlan, changes: Changes): Boolean {
        val bad = plan.links.filter { stamps.isInTheWay(it, plan.links) }
        if (bad.isEmpty()) return true
        val gone = plan.hangingOn(bad)
        val worker = workers[0]
        val news = worker.laid(plan, plan.links.filter { it !in gone }, plan.newLinkNumbers(plan.missing.size), hard) ?: return false
        changes.make(plan, gone, news)
        worker.cheaper(plan, plan.newLinkNumbers(plan.missing.size), hard)?.let { changes.make(plan, it.gone, it.news) }
        return true
    }

    private companion object {
        /** What a place that another net has costs in each round, in percent of a via. */
        val PRICES = intArrayOf(10, 20)

        /** One in so many nets may be open still. */
        const val FEW = 50

        /** How often all nets are looked at again while that saves anything. */
        const val MOST_ROUNDS = 3
        const val FEW_ROUNDS = 2

        /** How many nets are looked at at the same time, whatever the number of threads. */
        const val BATCH = 16
    }
}
