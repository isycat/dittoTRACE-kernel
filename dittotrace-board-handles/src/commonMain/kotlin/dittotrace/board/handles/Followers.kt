package dittotrace.board.handles

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.view.BoardOutline
import dittotrace.drawing.Figure
import dittotrace.geometry.Point
import dittotrace.geometry.squaredDistanceTo
import dittotrace.model.Layer

/** One end of the line or arc [handle], which is at [at]. */
data class LineEnd(val handle: Int, val isStart: Boolean, val at: Point)

/** An [end] that goes with a block. The whole line or arc goes with it where it [isWhole], or else its other end stays. */
data class Follower(val end: LineEnd, val isWhole: Boolean)

/**
 * The lines and arcs that join the ends [moved] of others. An arc comes along whole, and so does what joins its other end. Ends that
 * are near a moved one but not near each other are left alone, since it can not be told which one belongs to it. [excluded] items follow
 * nothing.
 */
fun Board.followersOf(moved: List<LineEnd>, excluded: Set<Int> = emptySet()): List<Follower> = FollowerSearch(this, excluded).of(moved)

private class FollowerSearch(private val board: Board, private val excluded: Set<Int>) {
    private class Place(val layer: Layer, val x: Int, val y: Int) {
        override fun equals(other: Any?) = other is Place && layer == other.layer && x == other.x && y == other.y

        override fun hashCode() = (x * HASH + y) * HASH + layer.hashCode()
    }

    /** The ends of all lines and arcs by the square they are in. */
    private val ends = HashMap<Place, MutableList<LineEnd>>()

    init {
        board.items.forEach { handle, item ->
            if (item is BoardShape &&
                handle !in excluded
            ) {
                item.ends(handle).forEach { ends.getOrPut(placeOf(item.layer, it.at), ::ArrayList) += it }
            }
        }
    }

    private fun placeOf(layer: Layer, at: Point) = Place(layer, at.x.floorDiv(SQUARE), at.y.floorDiv(SQUARE))

    private fun reachOn(layer: Layer): Long = if (layer == Layer.EDGE_CUTS) maxOf(REACH, BoardOutline.REACH.toLong()) else REACH

    private fun near(layer: Layer, at: Point, reach: Long): List<LineEnd> {
        val middle = placeOf(layer, at)
        return (-1..1).flatMap { x -> (-1..1).flatMap { y -> ends[Place(layer, middle.x + x, middle.y + y)].orEmpty() } }
            .filter { it.at.squaredDistanceTo(at) <= reach * reach }.sortedWith(compareBy({ it.handle }, { !it.isStart }))
    }

    fun of(moved: List<LineEnd>): List<Follower> {
        val seeds = ArrayDeque(moved)
        val known = moved.mapTo(HashSet()) { it.handle to it.isStart }
        val whole = HashSet<Int>()
        val found = ArrayList<Follower>()
        while (seeds.isNotEmpty()) {
            val seed = seeds.removeFirst()
            val layer = (board.items[seed.handle] as BoardShape).layer
            val reach = reachOn(layer)
            val group = near(layer, seed.at, reach).filter { it.handle !in whole && (it.handle to it.isStart) !in known }
            if (group.any { a -> group.any { it.at.squaredDistanceTo(a.at) > reach * reach } }) continue
            for (end in group) {
                if (end.handle in whole) continue
                known += end.handle to end.isStart
                val shape = board.items[end.handle] as BoardShape
                val isWhole = shape.figure is Figure.Arc
                found += Follower(end, isWhole)
                if (!isWhole) continue
                whole += end.handle
                shape.ends(end.handle).filterTo(seeds) { it.isStart != end.isStart }
            }
        }
        return found
    }

    private companion object {
        const val HASH = 31

        /** So near to each other ends join, except on the edge of the board, where it can be more. */
        const val REACH = 1000L
        const val SQUARE = BoardOutline.REACH
    }
}

/** The ends of a line or an arc, the start first. None for another shape. */
internal fun BoardShape.ends(handle: Int): List<LineEnd> = when (val figure = figure) {
    is Figure.Segment -> listOf(LineEnd(handle, true, figure.start), LineEnd(handle, false, figure.end))
    is Figure.Arc -> listOf(LineEnd(handle, true, figure.start), LineEnd(handle, false, figure.end))
    else -> emptyList()
}
