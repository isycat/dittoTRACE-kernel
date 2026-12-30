package dittotrace.autorouting

/** Links that the net under a [number] has, and others that cost less. */
internal class Offer(val number: Int, val gone: List<Link>, val news: List<Link>)

/** Whether its tracks may get longer for a via less. */
internal val NetPlan.isMovable: Boolean get() = share == Pressure.WHOLE

/** Something cheaper for [plan] where there is anything, as the net under [index], with the first new link under [number]. */
internal fun NetRouter.cheaper(plan: NetPlan, index: Int, number: Int, pressure: Pressure): Offer? {
    val before = plan.links.toList()
    val news = laid(plan, emptyList(), number, pressure) ?: return null
    return if (costOf(plan, news) < costOf(plan, before)) Offer(index, before, news) else null
}

/** Changes nets in one [lane], where others may have to make way for them. */
internal class Pushing(
    private val lane: Lane,
    private val costs: Costs,
    /** Whether there is so much to look at that good ways have to do where the best ones would take long. */
    private val isLarge: Boolean,
) {
    private val look = if (isLarge) Pressure.Look.BETTER else Pressure.Look.BEST
    private val hard = Pressure(0, isHard = true, look = look)
    private val router = lane.router
    private val stamps = router.stamps
    private val gap = router.gap

    /** What was changed, so that it can be taken back. */
    inner class Changes {
        private val before = LinkedHashMap<NetPlan, Pair<List<Link>, Long>>()

        /** How much more all of it costs than before. */
        val cost: Long get() = before.entries.sumOf { (plan, old) -> router.costOf(plan, plan.links) - old.second }

        /** The nets that were changed. */
        val plans: Set<NetPlan> get() = before.keys

        operator fun contains(plan: NetPlan): Boolean = plan in before

        fun make(plan: NetPlan, gone: Collection<Link>, news: List<Link>) {
            before.getOrPut(plan) { plan.links.toList() to router.costOf(plan, plan.links) }
            stamps.change(gone.toList(), plan.replace(gone.toSet(), news))
        }

        fun takeBack() {
            for ((plan, old) in before) lane.change(plan, old.first)
        }

        /** Makes the change that [offer] is, if nothing is in its way. */
        fun isTaken(offer: Offer): Boolean {
            val plan = lane.plans[offer.number]
            if (plan.links != offer.gone) return false
            make(plan, offer.gone, offer.news)
            val isFree = offer.news.none { stamps.isInTheWay(it, plan.links) }
            if (!isFree) takeBack()
            return isFree
        }
    }

    /**
     * Takes the [offer] and has those that are in its way go elsewhere, if that costs less in all, or less than it [mayLose] more, or
     * [isNeeded] whatever it costs. Gives what was changed then.
     */
    fun push(offer: Offer, isNeeded: Boolean = false, mayLose: Long = 0): Changes? {
        val plan = lane.plans[offer.number]
        if (plan.links != offer.gone) return null
        val changes = Changes()
        changes.make(plan, offer.gone, offer.news)
        val isDone = isCleared(plan, offer.news, changes, isNeeded, if (isNeeded && !isLarge) DEPTH else 0)
        if (isDone && (isNeeded || changes.cost < mayLose)) return changes
        changes.takeBack()
        return null
    }

    /**
     * Whether all that is in the way of [news], which are links of [plan], could go elsewhere, for about what was saved so far where it
     * is not [isNeeded]. Where one finds no free way others make way for it in turn, up to so many times as [depth], but never one that was
     * moved before.
     */
    private fun isCleared(plan: NetPlan, news: List<Link>, changes: Changes, isNeeded: Boolean, depth: Int): Boolean {
        val hit = lane.plans.filter { it !== plan && it.isHitBy(news) }
        return hit.all { isNeeded || it.isMovable } &&
            hit.all { makesWay(it, changes, isNeeded) || (depth > 0 && pushesOn(it, changes, depth)) } &&
            news.none { stamps.isInTheWay(it, plan.links) }
    }

    /** Lays the links of [plan] that others are in the way of where still others have to make way for them. */
    private fun pushesOn(plan: NetPlan, changes: Changes, depth: Int): Boolean {
        if (plan in changes) return false
        val gone = plan.hangingOn(plan.links.filter { stamps.isInTheWay(it, plan.links) })
        val pressure = Pressure(costs.via * PRICE / Pressure.WHOLE, isHard = false, look = look)
        val kept = plan.links.filter { it !in gone }
        val news = router.laid(plan, kept, plan.newLinkNumbers(plan.missing.size), pressure) ?: return false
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
        val worker = router
        // It can often save a little once it has made way.
        val most = if (isNeeded) Long.MAX_VALUE else worker.costOf(plan, gone.toList()) - changes.cost + costs.via
        val kept = plan.links.filter { it !in gone }
        val news = worker.laid(plan, kept, plan.newLinkNumbers(plan.missing.size), hard, most) ?: return false
        changes.make(plan, gone, news)
        worker.cheaper(plan, NONE, plan.newLinkNumbers(plan.missing.size), hard)?.let { changes.make(plan, it.gone, it.news) }
        return true
    }

    private companion object {
        /** How many nets in a row may have to make way for each other where one is open else. */
        const val DEPTH = 2

        /** What a place that another net has costs then, in percent of a via. */
        const val PRICE = 20
        const val NONE = -1
    }
}
