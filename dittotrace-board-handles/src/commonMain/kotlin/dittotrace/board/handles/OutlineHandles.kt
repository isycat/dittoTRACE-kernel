package dittotrace.board.handles

import dittotrace.board.BoardItem
import dittotrace.board.Generator
import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment

/** The corners and sides of closed outlines, numbered through all of [contours]. */
internal class OutlineHandles(private val contours: List<Polyline>, private val made: (Polygon) -> BoardItem) : ItemHandles {
    private val corners: List<Point> = contours.flatMap { it.points.toList() }

    /** The number of the first corner of each contour. */
    private val firsts: List<Int> = contours.runningFold(0) { sum, line -> sum + line.size }

    private fun neighbour(index: Int, step: Int): Int {
        val contour = firsts.indexOfLast { it <= index }.let { found -> if (found == contours.size) found - 1 else found }
        val first = firsts[contour]
        return first + (index - first + step).mod(firsts[contour + 1] - first)
    }

    override val all: List<Handle>
        get() = corners.mapIndexed { i, at -> Handle(HandleId(i), at, isPickable = true) } +
            corners.indices.map { Handle(HandleId(it, isSide = true), side(it).center, isPickable = true) }

    private fun side(index: Int) = Segment(corners[index], corners[neighbour(index, 1)])

    override fun moved(id: HandleId, to: Point): BoardItem {
        val now = corners.toMutableList()
        if (id.isSide) now.moveSide(id.index, to - side(id.index).center) else now[id.index] = to
        return with(now)
    }

    override fun shifted(ids: Set<HandleId>, way: Point): BoardItem {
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
        if (before == index || next == before) return
        val (a, b) = SlidingSide(corners[index], corners[next], corners[before], corners[after], isTriangle = before == after)
            .movedBy(way, this[before], this[after])
        this[index] = a
        this[next] = b
    }

    private fun with(now: List<Point>): BoardItem = made(
        Polygon(
            contours.mapIndexedTo(mutableListOf()) { i, line ->
                line.copy().also { copy ->
                    for (corner in line.indices) if (now[firsts[i] + corner] != line[corner]) copy.setPoint(corner, now[firsts[i] + corner])
                }
            },
        ),
    )
}

/** The handles of the outline of a field of vias. */
internal fun Generator.stitchedOutline(): ItemHandles? {
    if (type != Generator.VIA_STITCH) return null
    val line = (values[OUTLINE] as? Generator.Path)?.line?.takeIf { it.size > 0 } ?: return null
    return OutlineHandles(listOf(line)) { copy(values = values + (OUTLINE to Generator.Path(it.outline))) }
}

private const val OUTLINE = "outline"
