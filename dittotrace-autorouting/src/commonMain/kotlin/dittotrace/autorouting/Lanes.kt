package dittotrace.autorouting

import dittotrace.work.forEachInParallel
import dittotrace.work.threadCount
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.fetchAndIncrement

/** The nets and what they take up, as one thread changes them. */
internal class Lane(val ground: Ground, val plans: List<NetPlan>, val router: NetRouter) {
    fun change(number: Int, gone: Set<Link>, news: List<Link>) {
        val plan = plans[number]
        router.stamps.change(gone.toList(), plan.replace(gone, news))
    }

    /** Has the net under [number] have exactly these [links], in their order. */
    fun change(number: Int, links: List<Link>) = change(plans[number], links)

    fun change(plan: NetPlan, links: List<Link>) {
        val before = plan.links.toSet()
        val after = links.toSet()
        plan.become(links)
        router.stamps.change((before - after).toList(), (after - before).toList())
    }
}

/** Several of the same as [main], so that each thread can try what would come of a change without being in the way of the others. */
internal class Lanes(val main: Lane) {
    private val all: List<Lane> = listOf(main) + List(minOf(threadCount, MOST) - 1) {
        val copy = Ground(main.ground.lattice, main.ground.classes, main.ground.local, main.ground)
        Lane(copy, main.plans.map(NetPlan::copy), main.router.on(copy))
    }
    val count: Int get() = all.size

    /** Calls [action] for each number below [count], each time with a lane of the thread, which has to be then as it was before. */
    @OptIn(ExperimentalAtomicApi::class)
    fun forEachInParallel(count: Int, action: (Lane, Int) -> Unit) {
        val next = AtomicInt(0)
        forEachInParallel(minOf(count, all.size)) { number ->
            while (true) {
                val i = next.fetchAndIncrement()
                if (i >= count) break
                action(all[number], i)
            }
        }
    }

    /** Has the nets with the [numbers] be in all lanes as they are in the main one. */
    fun follow(numbers: Collection<Int>) {
        for (lane in all.drop(1)) for (number in numbers) lane.change(number, main.plans[number].links.toList())
    }

    /** Has the nets of all lanes look so far around for ways as those of the main one. */
    fun followMargins() {
        for (lane in all.drop(1)) lane.plans.forEachIndexed { number, plan -> plan.lookAsFarAs(main.plans[number].looks) }
    }

    private companion object {
        /** More of them take more memory than they are worth. */
        const val MOST = 8
    }
}
