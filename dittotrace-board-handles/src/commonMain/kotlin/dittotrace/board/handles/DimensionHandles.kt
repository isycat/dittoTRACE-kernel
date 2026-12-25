package dittotrace.board.handles

import dittotrace.board.BoardItem
import dittotrace.board.BoardText
import dittotrace.board.Dimension
import dittotrace.board.bar
import dittotrace.board.knee
import dittotrace.board.moved
import dittotrace.board.textPlace
import dittotrace.drawing.HorizontalAlign
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.lineProjection
import dittotrace.geometry.nearestPoint
import dittotrace.geometry.rotated
import dittotrace.geometry.rounded
import dittotrace.geometry.snapped45
import dittotrace.geometry.toReal
import dittotrace.handles.Handle
import dittotrace.handles.HandleId
import dittotrace.handles.ItemHandles
import kotlin.math.abs

/**
 * What a dimension measures from and to, then where its text is, and then the ends of the line between its arrows or the place where the
 * line of a radius turns. Only the first two can be moved together with handles of other items.
 */
internal class DimensionHandles(private val source: Dimension) : ItemHandles<BoardItem> {
    override val all: List<Handle> get() = with(source) {
        val others = if (kind == Dimension.Center) emptyList() else listOf(textPlace) + bar?.let { listOf(it.a, it.b) }.orEmpty()
        (listOf(start, end) + others + listOfNotNull(knee)).mapIndexed { i, at -> Handle(HandleId(i), at, isPickable = i <= END) }
    }

    override fun moved(id: HandleId, to: Point): BoardItem = with(source) {
        when {
            id.index == START -> withEnds(to, end)
            id.index == END -> withEnds(start, if (kind == Dimension.Center) start + (to - start).snapped45() else to)
            id.index == TEXT -> withTextMoved(to)
            kind is Dimension.Radial -> {
                val length = (Segment(start, end).lineProjection(to) - end).length
                copy(kind = Dimension.Radial(length)).withTextAt(this)
            }
            else -> withBarAt(if (id.index == BAR_START) start else end, to).withTextAlong(this)
        }
    }

    override fun shifted(ids: Set<HandleId>, way: Point): BoardItem = with(source) {
        withEnds(if (HandleId(START) in ids) start + way else start, if (HandleId(END) in ids) end + way else end)
    }

    private fun Dimension.withEnds(from: Point, to: Point): Dimension {
        val new = copy(start = from, end = to)
        return when (kind) {
            is Dimension.Straight -> new.withTextAlong(this)
            is Dimension.Radial -> new.withTextAt(this)
            is Dimension.Leader -> new.withTextBy(to - end)
            Dimension.Center -> new
        }
    }

    private fun Dimension.withTextBy(way: Point) = copy(text = text.moved(way) as BoardText)

    /** The text of a radius goes where the end of its line goes. */
    private fun Dimension.withTextAt(before: Dimension) = withTextBy(checkNotNull(knee) - checkNotNull(before.knee))

    private fun Dimension.withTextMoved(to: Point): Dimension = when (kind) {
        is Dimension.Straight -> copy(lines = lines.copy(textPlace = Dimension.TextPlace.FREE)).withTextBy(to - text.at)
        else -> (knee ?: end).let { corner -> withTextBy(corner + (to - corner).snapped45() - text.at) }
    }

    /** This with the end of its line that belongs to [measured] brought to [to]. */
    private fun Dimension.withBarAt(measured: Point, to: Point): Dimension = when (val kind = kind) {
        is Dimension.Aligned -> {
            val along = end - start
            val out = Segment(measured, measured + along.perpendicular).lineProjection(to) - measured
            copy(kind = kind.copy(height = if (out.cross(along) > 0) -out.length else out.length))
        }
        is Dimension.Orthogonal -> {
            val isVertical = isVerticalFor(to) ?: kind.isVertical
            copy(kind = kind.copy(height = (to - start).let { if (isVertical) it.x else it.y }, isVertical = isVertical))
        }
        else -> this
    }

    /** Whether a line at [p] measures up and down; null between the measured points, where both could be. */
    private fun Dimension.isVerticalFor(p: Point): Boolean? {
        val box = Box.ofCorners(start, end)
        val nearest = listOf(p - start, p - end).minBy { it.squaredLength }
        return when {
            p in box -> null
            box.width == 0L -> true
            box.height == 0L -> false
            p.x > box.left && p.x < box.right -> false
            p.y > box.top && p.y < box.bottom -> true
            else -> abs(nearest.y) < abs(nearest.x)
        }
    }

    /** This with its text as it was to the line between the arrows [before]. */
    private fun Dimension.withTextAlong(before: Dimension): Dimension {
        val old = checkNotNull(before.bar)
        val new = checkNotNull(bar)
        if (old == new) return this
        val from = before.textPlace
        val placed = if (lines.textPlace == Dimension.TextPlace.FREE) withTextBy(carried(from, old, new) - text.at) else this
        val at = placed.textPlace
        val format = text.content.format
        if (format.horizontal == HorizontalAlign.CENTER || isBefore(from, old) == isBefore(at, new)) return placed
        val turned = if (format.horizontal == HorizontalAlign.LEFT) HorizontalAlign.RIGHT else HorizontalAlign.LEFT
        val content = placed.text.content
        return placed.copy(text = placed.text.copy(content = content.copy(format = format.copy(horizontal = turned))))
    }

    private companion object {
        const val START = 0
        const val END = 1
        const val TEXT = 2
        const val BAR_START = 3

        /** Whether a text at [p] is off the left end of [line], or below it where the line is upright. */
        fun isBefore(p: Point, line: Segment): Boolean {
            val along = line.lineProjection(p)
            val off = along - line.nearestPoint(along)
            return off.x < 0 || (off.x == 0 && off.y > 0)
        }

        /** Where a text at [p] beside [old] is beside [new]: as far along it and as far off it. */
        fun carried(p: Point, old: Segment, new: Segment): Point {
            val turn = Angle.of(old.b - old.a) - Angle.of(new.b - new.a)
            fun turned(way: Point) = way.rotated(Point.ZERO, turn)
            val along = (p - old.a).dot(old.b - old.a)
            if (along in 0..(old.b - old.a).squaredLength) {
                val foot = old.nearestPoint(p)
                val ratio = (foot - old.a).toReal().length / maxOf(1.0, (old.b - old.a).toReal().length)
                return new.a + ((new.b - new.a).toReal() * ratio).rounded() + turned(p - foot)
            }
            val nearest = if (along < 0) old.a else old.b
            val isAtStart = (new.a - new.center).dot(turned(p - old.center)) > 0
            return (if (isAtStart) new.a else new.b) + turned(p - nearest)
        }
    }
}
