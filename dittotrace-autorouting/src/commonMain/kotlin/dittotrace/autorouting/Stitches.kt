package dittotrace.autorouting

import dittotrace.board.Via
import dittotrace.board.connectivity.Node
import dittotrace.geometry.Point
import dittotrace.routing.RoutedVia
import dittotrace.routing.RoutingBench
import dittotrace.routing.World
import dittotrace.routing.firstObstacle
import dittotrace.work.StopSign
import kotlin.random.Random

/** Joins pieces of zones that tracks have cut off, each by a via to copper of its net on another layer. */
internal class Stitches(private val scope: Scope, private val stop: StopSign, private val random: Random) {
    fun laid(state: Standing): Standing {
        if (!scope.mindsIslands) return state
        var now = state
        repeat(ROUNDS) {
            val next = if (stop.isUp()) null else stitched(now)
            if (next == null) return now
            now = next
        }
        return now
    }

    /** [state] with vias in the pieces that have room for one, or null where that is no good. */
    private fun stitched(state: Standing): Standing? {
        val connectivity = state.book.facts.connectivity.value
        val loose = HashMap<Int, List<Node.Island>>()
        for (net in scope.nets) {
            val islands = connectivity.wiring(net).clusters.filter { it.isOrphaned }.flatMap { it.nodes }.filterIsInstance<Node.Island>()
            if (islands.isNotEmpty()) loose[net] = islands.filter { !it.isThieving }
        }
        if (loose.isEmpty()) return null
        val bench = RoutingBench(state.book)
        val sizes = SizeClasses(bench, state.book.facts, loose.keys.toList())
        val branch = bench.world.branch()
        var left = scope.mostVias - scope.oldVias - state.vias
        for ((net, islands) in loose) {
            val held = connectivity.wiring(net).clusters.filter { !it.isOrphaned }.flatMap { it.nodes }.filterIsInstance<Node.Island>()
            val forms = generateSequence(sizes.of.getValue(net)) { it.narrow }.map { it.via }.toList()
            for (island in islands) {
                val via = if (left >
                    0
                ) {
                    viaIn(island, held) { at -> forms.map { RoutedVia(at, it, net) }.firstOrNull(branch::hasRoomFor) }
                } else {
                    null
                }
                if (via != null) {
                    branch.add(via)
                    left--
                }
            }
        }
        if (branch.added.isEmpty()) return null
        val known = state.book.facts.board.all<Via>().mapTo(HashSet()) { it.id }
        val vias = bench.boardWith(branch, random).all<Via>().filterNot { it.id in known }
        return with(state, vias).takeIf { it !== state }
    }

    /** [state] with those of [vias] that do no harm: one can cut the copper of another net in two. */
    private fun with(state: Standing, vias: List<Via>): Standing {
        if (vias.isEmpty() || stop.isUp()) return state
        val now = state.after(state.book.after(state.book.facts.board.edited { vias.forEach(::add) }))
        // Warnings are put up with, as a piece that is cut off is worse.
        if (now.wrong <= state.wrong) return now
        val half = vias.size / 2
        return if (half == 0) state else with(with(state, vias.take(half)), vias.drop(half))
    }

    /** The first via that [viaAt] gives for a place on [island] where one of [held] is on another layer. */
    private fun viaIn(island: Node.Island, held: List<Node.Island>, viaAt: (Point) -> RoutedVia?): RoutedVia? {
        val box = island.box
        val others = held.filter { it.layer != island.layer && it.box.intersects(box) }
        val step = maxOf(maxOf(box.width, box.height).toInt() / MOST_STEPS, LEAST_STEP)
        for (y in box.top + step / 2..box.bottom step step) {
            for (x in box.left + step / 2..box.right step step) {
                val at = Point(x, y)
                val isInside = scope.options.area?.contains(at) != false && island.covers(at) && others.any { it.covers(at) }
                (if (isInside) viaAt(at) else null)?.let { return it }
            }
        }
        return null
    }

    private val Standing.wrong: Int get() = gaps.size + errors

    private companion object {
        /** A piece can be joined to one that was loose itself before. */
        const val ROUNDS = 2

        /** How many places are tried along each side of a piece at most, and how far apart they are at least. */
        const val MOST_STEPS = 40
        const val LEAST_STEP = 100_000
    }
}

private fun World.hasRoomFor(via: RoutedVia): Boolean = firstObstacle(via) == null
