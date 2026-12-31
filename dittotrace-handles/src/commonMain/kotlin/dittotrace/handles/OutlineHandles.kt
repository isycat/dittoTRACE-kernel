package dittotrace.handles

import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.setPoint
import dittotrace.geometry.toList

/** The corners and sides of outlines, numbered through all of [contours]. An open one has no side from its last corner to its first. */
class OutlineHandles<T>(private val contours: List<Polyline>, private val made: (Polygon) -> T) : ItemHandles<T> {
    private val corners: List<Point> = contours.flatMap { it.points.toList() }

    /** The number of the first corner of each contour. */
    private val firsts: List<Int> = contours.runningFold(0) { sum, line -> sum + line.size }

    private fun contourOf(index: Int): Int =
        firsts.indexOfLast { it <= index }.let { found -> if (found == contours.size) found - 1 else found }

    /** Whether the side from the corner [index] on is none, for that is the last of an open line. */
    private fun isGap(index: Int): Boolean = contourOf(index).let { !contours[it].isClosed && index == firsts[it + 1] - 1 }

    private fun neighbour(index: Int, step: Int): Int {
        val contour = contourOf(index)
        val first = firsts[contour]
        return first + (index - first + step).mod(firsts[contour + 1] - first)
    }

    override val all: List<Handle>
        get() = corners.mapIndexed { i, at -> Handle(HandleId(i), at, isPickable = true) } +
            corners.indices.filterNot(::isGap).map { Handle(HandleId(it, isSide = true), side(it).center, isPickable = true) }

    private fun side(index: Int) = Segment(corners[index], corners[neighbour(index, 1)])

    override fun moved(id: HandleId, to: Point): T {
        val now = corners.toMutableList()
        if (id.isSide) now.moveSide(id.index, to - side(id.index).center) else now[id.index] = to
        return with(now)
    }

    override fun shifted(ids: Set<HandleId>, way: Point): T {
        val now = corners.toMutableList()
        val moving = ids.flatMapTo(HashSet()) { if (it.isSide) listOf(it.index, neighbour(it.index, 1)) else listOf(it.index) }
        for (i in moving) now[i] = corners[i] + way
        ids.filter { it.isSide }.sorted().forEach { now.moveSide(it.index, way) }
        return with(now)
    }

    private fun MutableList<Point>.moveSide(index: Int, way: Point) {
        val next = neighbour(index, 1)
        val before = neighbour(index, -1)
        val after = neighbour(next, 1)
        if (isGap(index) || next == index) return
        // The free ends of an open line go square to the side.
        val across = (corners[next] - corners[index]).perpendicular
        val isFirst = isGap(before)
        val isLast = isGap(next)
        if (before == next && !isFirst) return
        val (a, b) = SlidingSide(
            corners[index],
            corners[next],
            if (isFirst) corners[index] + across else corners[before],
            if (isLast) corners[next] + across else corners[after],
            isTriangle = before == after && !isFirst && !isLast,
        ).movedBy(way, if (isFirst) corners[index] + across else this[before], if (isLast) corners[next] + across else this[after])
        this[index] = a
        this[next] = b
    }

    private fun with(now: List<Point>): T = made(
        Polygon(
            contours.mapIndexedTo(mutableListOf()) { i, line ->
                line.copy().also { copy ->
                    for (corner in line.indices) if (now[firsts[i] + corner] != line[corner]) copy.setPoint(corner, now[firsts[i] + corner])
                }
            },
        ),
    )
}
