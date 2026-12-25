package dittotrace.board.connectivity

import dittotrace.board.Nets
import dittotrace.geometry.Point
import dittotrace.geometry.squaredDistanceTo

/** A line to be routed as it is seen while items move. */
data class MovingGap(val net: Int, val from: Point, val to: Point)

/**
 * The shortest line for each net from the items under [handles], moved by [offset], to the rest of the board, and the lines
 * between those items. Nets that are on them alone have none to the rest.
 */
fun Connectivity.gapsWhileMoving(handles: Collection<Int>, offset: Point): List<MovingGap> {
    val moving = handles.toHashSet()
    val byNet = moving.flatMap(::nodesOfItem).filter { it.net != Nets.NONE && it !is Node.Island }.groupBy { it.net }
    return byNet.keys.sorted().flatMap { net ->
        val wiring = wiring(net)
        val own = byNet.getValue(net).flatMap { it.joints }.map { it + offset }
        val across = nearest(own, wiring.joints.filter { it.node.key.handle !in moving })
        val within = wiring.gaps.filter { it.from.node.key.handle in moving && it.to.node.key.handle in moving }
        listOfNotNull(across?.let { (from, to) -> MovingGap(net, from, to) }) +
            within.map { MovingGap(net, it.from.at + offset, it.to.at + offset) }
    }
}

/** The nearest two places, one of each list, where [others] go from left to right. */
private fun nearest(own: List<Point>, others: List<Joint>): Pair<Point, Point>? {
    var least = Long.MAX_VALUE
    var best: Pair<Point, Point>? = null
    for (p in own) {
        fun tryAt(i: Int): Boolean {
            val other = others[i].at
            val across = other.x.toLong() - p.x
            if (across * across > least) return false
            val distance = p.squaredDistanceTo(other)
            if (distance < least) {
                least = distance
                best = p to other
            }
            return true
        }
        val start = others.binarySearch { it.at.compareTo(p) }.let { if (it < 0) -it - 1 else it }
        for (i in start until others.size) if (!tryAt(i)) break
        for (i in start - 1 downTo 0) if (!tryAt(i)) break
    }
    return best
}
