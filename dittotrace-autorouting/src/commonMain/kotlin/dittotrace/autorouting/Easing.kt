package dittotrace.autorouting

import dittotrace.board.checks.Violation
import dittotrace.board.rules.partner
import dittotrace.board.view.PlacedItem
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.routing.ComfortPass
import dittotrace.routing.RoutingBench
import dittotrace.work.StopSign
import kotlin.random.Random

/**
 * Makes routes comfortable once all is laid: they are as short as the rules let them be until then, so many are as near to the edge, to
 * pads and to each other as is allowed, also where there is room.
 */
internal class Easing(private val scope: Scope, private val stop: StopSign, private val random: Random) {
    /** [state] with its routes farther from things, or as it is where that breaks something. */
    fun of(state: Standing): Standing {
        // Those that are as long as they are to be, or side by side with another one, stay so.
        val fixed = scope.nets.filterTo(HashSet()) { it in scope.withLengths || state.book.facts.partner(it) != null }
        val still = ArrayList<Box>()
        repeat(MOST_TRIES) { number ->
            val now = moved(state) { scope.isOurs(it) && it.net !in fixed && still.none { box -> box.intersects(it.box) } }
            if (now == null || isAsGood(now, state)) return now ?: state
            // Another try is made with all as it was where that did harm. What does it can be of any net, such as one that cuts a spoke.
            val places = harmedIn(now, state)
            still += places.map { Box(it.x, it.y, it.x, it.y).inflated(NEAR * (number + 1)) }
            if (places.isEmpty() || stop.isUp()) return state
        }
        return state
    }

    /** [state] with what [isMovable] moved, or null if nothing was. */
    private fun moved(state: Standing, isMovable: (PlacedItem) -> Boolean): Standing? {
        val bench = RoutingBench(state.book)
        val branch = bench.world.branch()
        val pass = ComfortPass(branch, isMovable, scope.options.area, stop, keepsBundles = !scope.isMiddling)
        pass.run()
        return if (pass.hasMoved) state.after(state.book.after(bench.boardWith(branch, random)), isWhole = true) else null
    }

    private fun isAsGood(now: Standing, before: Standing): Boolean {
        val isNoWorse = now.allFaults.size <= before.allFaults.size && now.errors <= before.errors && now.misses <= before.misses
        return isNoWorse && now.allGaps.size <= before.allGaps.size
    }

    /** The places where something is wrong or open [now] and was not [before]. */
    private fun harmedIn(now: Standing, before: Standing): Set<Point> {
        fun keyOf(fault: Violation) = fault.check to fault.at
        val known = before.allFaults.mapTo(HashSet(), ::keyOf)
        val open = before.allGaps.flatMapTo(HashSet()) { listOf(it.from.at, it.to.at) }
        val gaps = now.allGaps.flatMap { listOf(it.from.at, it.to.at) }.filter { it !in open }
        return now.allFaults.filter { keyOf(it) !in known }.mapTo(HashSet()) { it.at } + gaps
    }

    private companion object {
        const val MOST_TRIES = 4

        /** How far around what went wrong nothing is moved in the next try, and twice that in the one after it. */
        const val NEAR = 1_500_000
    }
}
