package dittotrace.autorouting

import dittotrace.board.rules.RuleBook
import dittotrace.geometry.Box
import dittotrace.routing.RoutingBench
import dittotrace.work.StopSign
import dittotrace.work.mapInParallel
import kotlin.random.Random

/** Gives tracks that are shorter than rules want them turns, where there is room or where others can go elsewhere. */
internal class Lengths(private val scope: Scope, private val stop: StopSign, private val random: Random) {
    private val detours = Detours(scope, stop)

    /** How often nets were laid anew. */
    private val times = HashMap<Int, Int>()

    /**
     * [book] with the tracks of [nets] as long as rules want them, as far as that goes. Others are taken out that are in the way. What is
     * right then stays as it is until this is asked again. Up to [steps] times one that is not right is laid some other way.
     */
    fun matched(book: RuleBook, nets: List<Int>, steps: Int): RuleBook {
        scope.kept = emptySet()
        val start = LengthTry.of(book, nets, scope.withLengths)
        var now = start.later(turned(start, random))
        var best = now
        var left = steps
        while (best.score > 0 && left-- > 0 && !stop.isUp()) {
            val net = now.bad.minBy { times[it] ?: 0 }
            times[net] = (times[net] ?: 0) + 1
            val before = now
            // The others found no room for turns before.
            val hopeless = before.bad.toSet() - net
            val randoms = List(WAYS_AT_ONCE) { Random(random.nextInt()) }
            val laid = mapInParallel(randoms.size) { i -> detours.laid(before, net, left * WAYS_AT_ONCE + i, randoms[i]) }
            val tries = mapInParallel(laid.size) { i ->
                val longer = laid[i].let { it.later(turned(it, randoms[i], hopeless)) }
                detours.settled(longer, net, randoms[i])
            }
            val next = tries.minBy { it.cost(scope) }
            // What costs a little more may lead on, such as where one that pushed another out is right itself.
            if (next.cost(scope) <= best.cost(scope) + SLACK) now = next
            if (next.cost(scope) <= best.cost(scope)) best = next
        }
        scope.kept = best.kept
        return best.book
    }

    /** The book of [before] with turns in all tracks that are too short, as far as that goes, but for those of nets that are [hopeless]. */
    private fun turned(before: LengthTry, random: Random, hopeless: Set<Int> = emptySet()): RuleBook {
        val wishes = before.wishes().filter { it.net !in hopeless }
        if (wishes.isEmpty()) return before.book
        val boxes = wishes.flatMap { it.keys }.mapNotNull { before.book.facts.view[it]?.box }
        val bench = RoutingBench(before.book, boxes.reduce(Box::merged).inflated(LengthDesk.FARTHEST))
        val desk = LengthDesk(scope, before, bench)
        for (wish in wishes) if (!desk.grant(wish, false)) desk.grant(wish, true)
        var book = before.book
        var left = ROUNDS
        while (left-- > 0 && desk.world.added.isNotEmpty()) {
            book = before.book.after(bench.boardWith(desk.world, random))
            // Very short pieces do not count where rules ask how far it is from one part to another, so what came of it is measured.
            val off = before.later(book).off.groupBy { it.net }
            if (wishes.count { desk.corrected(it, off[it.net].orEmpty()) } == 0) return book
        }
        return if (desk.world.added.isEmpty()) before.book else book
    }

    private companion object {
        /** How often what got longer is measured, and made anew where it is not right. */
        const val ROUNDS = 4
        const val WAYS_AT_ONCE = 4

        /** How much worse than the best what is gone on from may be. */
        const val SLACK = 6
    }
}
