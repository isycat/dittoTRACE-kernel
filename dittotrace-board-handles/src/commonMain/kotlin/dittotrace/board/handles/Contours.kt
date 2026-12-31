package dittotrace.board.handles

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.board.Zone
import dittotrace.board.constraints.withCornersShifted
import dittotrace.drawing.Figure
import dittotrace.geometry.Arc
import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.add
import dittotrace.geometry.chamfer
import dittotrace.geometry.insert
import dittotrace.geometry.isNotEmpty
import dittotrace.geometry.nearestPoint
import dittotrace.geometry.remove
import dittotrace.geometry.setPoint
import dittotrace.geometry.squaredDistanceTo
import dittotrace.handles.HandleId
import dittotrace.model.Uuid
import kotlin.random.Random

/** A cut corner takes away this part of the shorter side next to it, but no more than [MOST_CUT]. */
private const val CUT_PART = 0.25
private const val MOST_CUT = 5_000_000
private const val LEAST_CORNERS = 3

private val BoardItem.polygon: Polygon? get() = when (this) {
    is Zone -> outline
    is BoardShape -> (figure as? Figure.Polygon)?.let { Polygon(it.line) }
    else -> null
}

private fun BoardItem.with(polygon: Polygon): BoardItem = when (this) {
    is Zone -> copy(outline = polygon, isFilled = false, fills = emptyMap())
    is BoardShape -> copy(graphic = graphic.copy(figure = Figure.Polygon(polygon.outline)))
    else -> this
}

/** This item without the sides of its outline that have no length, unless nothing would be left of it. */
fun BoardItem.withoutEmptySides(): BoardItem {
    val polygon = polygon ?: return this
    fun Polyline.emptySides() = indices.filter { size > 1 && this[it] == this[(it + 1) % size] }
    val empty = polygon.contours.map { it.emptySides() }
    if (empty.all { it.isEmpty() } || polygon.size - empty.sumOf { it.size } < LEAST_CORNERS) return this
    val contours = polygon.contours.zip(empty) { line, sides -> line.copy().also { sides.asReversed().forEach(it::remove) } }
    return with(Polygon(contours.filterTo(mutableListOf()) { it.isNotEmpty() }))
}

/** The contour and the corner in it that a handle of an outline is. */
private fun Polygon.placeOf(id: HandleId): Pair<Int, Int>? {
    var corner = id.index
    contours.forEachIndexed { i, line -> if (corner < line.size) return i to corner else corner -= line.size }
    return null
}

/** This board with a corner more on the outline of the item [handle], where its nearest side is nearest to [p]. */
private fun Board.withCornerOn(handle: Int, polygon: Polygon, p: Point): Board? {
    val (contour, side) = polygon.contours.flatMapIndexed { i, line -> (0 until line.segmentCount).map { i to it } }
        .minByOrNull { (i, side) -> polygon.contours[i].segment(side).run { nearestPoint(p).squaredDistanceTo(p) } } ?: return null
    val line = polygon.contours[contour].segment(side)
    val at = line.nearestPoint(p).takeIf { it != line.a && it != line.b } ?: line.center
    val index = side + 1
    val item = items[handle]
    val new = item.with(
        Polygon(
            polygon.contours.mapIndexedTo(mutableListOf()) { i, line ->
                if (i ==
                    contour
                ) {
                    line.with(index, at)
                } else {
                    line
                }
            },
        ),
    )
    return edited { set(handle, new) }.withShifted(item, contour, index, 1)
}

private fun Polyline.with(index: Int, p: Point): Polyline = copy().also { if (index == size) it.add(p) else it.insert(index, p) }

private fun Board.withShifted(item: BoardItem, contour: Int, index: Int, by: Int): Board =
    if (item is BoardShape && contour == 0) withCornersShifted(item.id, index, by) else this

/**
 * This board with a corner more on the item [handle] at the place nearest to [p]. A line or an arc is parted there, and what held its
 * end holds the end of the new part. Null where the item can have no more corners.
 */
fun Board.withCornerAdded(handle: Int, p: Point, random: Random = Random.Default): Board? {
    val item = items[handle]
    val polygon = item.polygon
    return if (polygon != null) withCornerOn(handle, polygon, p) else (item as? BoardShape)?.let { withLineSplit(handle, it, p, random) }
}

private fun Figure.splitAt(p: Point): Pair<Figure, Figure>? = when (this) {
    is Figure.Segment -> Segment(start, end).nearestPoint(p).let { Figure.Segment(start, it) to Figure.Segment(it, end) }
    is Figure.Arc -> Arc(start, mid, end, 0).nearestPoint(p).let {
        Figure.Arc.about(center, start, it) to Figure.Arc.about(center, it, end)
    }
    else -> null
}

private fun Board.withLineSplit(handle: Int, shape: BoardShape, p: Point, random: Random): Board? {
    val (first, second) = shape.figure.splitAt(p) ?: return null
    val rest = shape.copy(id = Uuid.random(random), graphic = shape.graphic.copy(figure = second))
    val end = Constraint.Member(shape.id, Constraint.Anchor.END)
    fun moved(member: Constraint.Member) = if (member == end) member.copy(id = rest.id) else member
    val constraints = ArrayList<Pair<Int, Constraint>>()
    items.forEach { at, held ->
        if (held is Constraint && held.members.any { moved(it) != it }) constraints += at to held.copy(members = held.members.map(::moved))
    }
    return edited {
        set(handle, shape.copy(graphic = shape.graphic.copy(figure = first)))
        add(rest)
        constraints.forEach { (at, held) -> set(at, held) }
    }
}

/** This board without the corner [id] of the item [handle]. A hole of three corners goes as a whole. Null where the outline has only three. */
fun Board.withCornerRemoved(handle: Int, id: HandleId): Board? {
    val item = items[handle]
    val (contour, corner) = item.polygon?.placeOf(id)?.takeUnless { id.isSide } ?: return null
    val contours = checkNotNull(item.polygon).contours.toMutableList()
    val line = contours[contour]
    if (line.size <= LEAST_CORNERS && contour == 0) return null
    if (line.size > LEAST_CORNERS) contours[contour] = line.copy().also { it.remove(corner) } else contours.removeAt(contour)
    return edited { set(handle, item.with(Polygon(contours))) }.withShifted(item, contour, corner, -1)
}

/** This board with the corner [id] of the item [handle] cut off. Null where that can not be done. */
fun Board.withCornerCut(handle: Int, id: HandleId): Board? {
    val item = items[handle]
    val (contour, corner) = item.polygon?.placeOf(id)?.takeUnless { id.isSide } ?: return null
    val contours = checkNotNull(item.polygon).contours.toMutableList()
    val line = contours[contour]
    val before = Segment(line[(corner + line.size - 1) % line.size], line[corner])
    val after = Segment(line[(corner + 1) % line.size], line[corner])
    val setback = minOf(MOST_CUT.toDouble(), before.length * CUT_PART, after.length * CUT_PART).toInt()
    val cut = chamfer(before, after, setback, setback)?.takeIf { it.first != null && it.second != null } ?: return null
    val new = line.copy().also {
        it.setPoint(corner, cut.piece.a)
        it.insertAfter(corner, cut.piece.b)
    }
    contours[contour] = new
    return edited { set(handle, item.with(Polygon(contours))) }
        .withShifted(item, contour, corner + 1, 1).withShifted(item, contour, corner, -1).withShifted(item, contour, corner, 1)
}

private fun Polyline.insertAfter(index: Int, p: Point) = if (index == lastIndex) add(p) else insert(index + 1, p)
