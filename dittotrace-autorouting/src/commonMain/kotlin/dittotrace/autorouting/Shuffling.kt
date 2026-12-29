package dittotrace.autorouting

import dittotrace.work.StopSign
import dittotrace.work.forEachInParallel
import dittotrace.work.threadCount
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.fetchAndIncrement
import kotlin.random.Random

/**
 * Takes out what is around some via, lays all of that anew in another order, and keeps what costs less than before. So several nets can
 * change at once where none of them could alone. Many places are tried at the same time, each as if it were the only one, so what comes of
 * it does not depend on how many threads there are.
 */
internal class Shuffling(
    ground: Ground,
    private val costs: Costs,
    private val plans: List<NetPlan>,
    router: NetRouter,
    private val stop: StopSign,
    private val glimpses: Glimpses? = null,
) {
    /** The nets as one thread changes them. */
    private class Lane(val ground: Ground, val plans: List<NetPlan>, val router: NetRouter) {
        fun change(number: Int, gone: Set<Link>, news: List<Link>) {
            val plan = plans[number]
            router.stamps.change(gone.toList(), plan.replace(gone, news))
        }

        fun change(number: Int, links: List<Link>) = change(number, plans[number].links.toSet(), links)
    }

    /** Nets with other links than they had, which cost so much [less], all in all. */
    private class Find(val links: Map<Int, List<Link>>, val less: Long)

    private val main = Lane(ground, plans, router)
    private val lanes = listOf(main) + List(minOf(threadCount, BATCH) - 1) {
        val copy = Ground(ground.lattice, ground.classes, ground.local, ground)
        Lane(copy, plans.map(NetPlan::copy), router.on(copy))
    }
    private val lattice = ground.lattice

    @OptIn(ExperimentalAtomicApi::class)
    fun run() {
        for (first in 0 until TRIES step BATCH) {
            if (stop.isUp()) return
            val vias = plans.flatMap { plan -> plan.links.flatMap { main.router.viasOf(it) } }.distinct()
            if (vias.isEmpty()) return
            val next = AtomicInt(0)
            val finds = arrayOfNulls<Find>(BATCH)
            forEachInParallel(BATCH, { lanes[next.fetchAndIncrement()] }) { lane, i -> finds[i] = find(lane, vias, Random(first + i)) }
            val changed = HashSet<Int>()
            for (find in finds.filterNotNull().sortedByDescending { it.less }) {
                if (find.links.keys.none { it in changed } && isTaken(find)) changed += find.links.keys
            }
            glimpses?.showIfDue()
        }
    }

    private fun costOf(lane: Lane): Long = lane.plans.sumOf { lane.router.costOf(it, it.links) }

    /** Lays what is around one of the [vias] anew. Leaves all in the [lane] as it was. */
    private fun find(lane: Lane, vias: List<Int>, random: Random): Find? {
        val at = vias[random.nextInt(vias.size)]
        val x = at % lattice.width
        val y = at / lattice.width
        val reach = REACHES[random.nextInt(REACHES.size)]
        val area = Window(x, y, x, y).inflated(reach, lattice.whole)
        val isWhole = random.nextInt(WHOLE_SHARE) == 0
        val hit = lane.plans.indices.filter { number ->
            lane.plans[number].let {
                it.share == Pressure.WHOLE &&
                    it.links.any { it.isIn(area) }
            }
        }
            .shuffled(random).take(COUNTS[random.nextInt(COUNTS.size)])
        if (hit.size < 2) return null
        val before = costOf(lane)
        val old = hit.associateWith { lane.plans[it].links.toList() }
        val margins = hit.associateWith { number -> lane.plans[number].missing.map { it.margin } }
        var most = costs.via.toLong()
        for (number in hit) {
            val plan = lane.plans[number]
            val gone = if (isWhole) plan.links.toSet() else plan.hangingOn(plan.links.filter { it.isIn(area) })
            most += lane.router.priceOf(plan, gone.toList())
            lane.change(number, gone, emptyList())
        }
        val isLaid = isLaid(lane, hit, most)
        val less = if (isLaid) before - costOf(lane) else -1
        // What costs the same can lead on.
        val find = if (less >= 0) Find(hit.associateWith { lane.plans[it].links.toList() }, less) else null
        for ((number, links) in old) {
            lane.change(number, links)
            lane.plans[number].missing.forEachIndexed { i, missing -> missing.margin = margins.getValue(number)[i] }
        }
        return find
    }

    /** Whether there is room for all that the nets [hit] miss, one after another, for no more than [most]. */
    private fun isLaid(lane: Lane, hit: List<Int>, most: Long): Boolean {
        var left = most
        return hit.all { number ->
            val plan = lane.plans[number]
            val news = lane.router.laid(plan, plan.links, plan.newLinkNumbers(plan.missing.size), HARD, left)
            if (news != null) {
                left -= lane.router.priceOf(plan, news)
                lane.change(number, emptySet(), news)
            }
            news != null
        }
    }

    /** Changes the nets for good as [find] says if they have room still and it costs less still, now that others may have changed too. */
    private fun isTaken(find: Find): Boolean {
        val before = costOf(main)
        val old = find.links.mapValues { (number, _) -> plans[number].links.toList() }
        for ((number, links) in find.links) main.change(number, links)
        val isGood = find.links.keys.none { number ->
            plans[number].let { plan -> plan.links.any { main.router.stamps.isInTheWay(it, plan.links) } }
        }
        if (!isGood || costOf(main) > before) {
            for ((number, links) in old) main.change(number, links)
            return false
        }
        for (lane in lanes.drop(1)) for (number in find.links.keys) lane.change(number, plans[number].links.toList())
        return true
    }

    private fun Link.isIn(area: Window): Boolean = bounds.meets(area, 0) && places.any {
        val at = it % lattice.size
        area.contains(at % lattice.width, at / lattice.width)
    }

    private companion object {
        val HARD = Pressure(0, isHard = true, look = Pressure.Look.BEST)

        /** How many places are tried before what came of them is put on the board, whatever the number of threads. */
        const val BATCH = 8
        const val TRIES = 240

        /** How far around a via nets are looked for, in places of the lattice, and how many are taken at most. */
        val REACHES = intArrayOf(25, 50, 100, 200, 400)
        val COUNTS = intArrayOf(3, 6, 10)

        /** One time in so many all of those nets is taken out, and else only what is near. */
        const val WHOLE_SHARE = 3
    }
}
