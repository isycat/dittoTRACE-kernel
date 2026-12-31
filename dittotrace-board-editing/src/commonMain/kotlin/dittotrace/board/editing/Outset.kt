package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.PlacedPad
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Rectangle
import dittotrace.geometry.Segment
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.add
import dittotrace.geometry.isArcSegment
import dittotrace.geometry.outline
import dittotrace.geometry.resized
import dittotrace.geometry.rotated
import dittotrace.model.Layer
import dittotrace.model.Uuid
import kotlin.math.max
import kotlin.random.Random

/** How lines are drawn around things: [distance] away from them, or inside them where that is below zero. */
data class Outset(
    val distance: Int,
    val hasRoundCorners: Boolean = true,
    /** The layer that the lines are on; null for that of what they go around. */
    val layer: Layer? = null,
    /** How wide the lines are; null for those of what they go around. */
    val width: Int? = null,
    /** Rectangles have their corners on a grid of this size. */
    val grid: Int? = null,
    val replacesShapes: Boolean = false,
)

/** This board with lines around the shapes and the pads of footprints that [keys] name. */
fun Board.withOutset(keys: List<ItemKey>, outset: Outset, random: Random = Random.Default): ShapesChanged {
    var done = 0
    var failed = 0
    val board = edited {
        for (key in keys) {
            val item = items[key.handle]
            val drawn = when {
                key.part == ItemKey.Part.PAD && item is Footprint -> item.placed.pads[key.index].outsets(outset)
                item is BoardShape -> listOf(item.outsetFigures(outset)?.map { item.lineOf(it, outset) })
                else -> emptyList()
            }
            for (shapes in drawn) {
                if (shapes == null) failed++ else done++
                shapes?.forEach { add(it.copy(id = Uuid.random(random))) }
            }
            val isReplaced = outset.replacesShapes && item is BoardShape && drawn.isNotEmpty() && null !in drawn
            if (isReplaced) remove(key.handle)
        }
    }
    return ShapesChanged(board, done, failed)
}

private fun BoardShape.lineOf(figure: Figure, outset: Outset) =
    BoardShape(id, Graphic(figure, Stroke(outset.width ?: graphic.stroke.width)), outset.layer ?: layer)

private fun BoardShape.outsetFigures(outset: Outset): List<Figure>? {
    val distance = outset.distance
    return when (val figure = figure) {
        is Figure.Rectangle -> outset.rectangle(
            figure.box.inflated(distance),
            if (outset.hasRoundCorners) figure.cornerRadius + distance else 0,
        )
        is Figure.Circle -> outset.circle(figure.center, figure.radius + distance)
        is Figure.Segment -> if (distance <= 0) {
            null
        } else if (outset.hasRoundCorners) {
            ThickSegment(figure.start, figure.end, 2 * distance).outline().figures()
        } else {
            val along = (figure.end - figure.start).resized(distance)
            val across = along.rotated(Angle.QUARTER)
            val corners = listOf(
                figure.start - along + across,
                figure.start - along - across,
                figure.end + along - across,
                figure.end + along + across,
            )
            listOf(Figure.Polygon(Polyline(corners, closed = true)))
        }
        is Figure.Arc -> if (figure.radius < distance || distance <= 0) null else outsetArc(figure, distance)
        else -> null
    }
}

private fun outsetArc(figure: Figure.Arc, distance: Int): List<Figure> {
    val out = (figure.start - figure.center).resized(distance)
    val outer = Arc.about(figure.center, figure.start + out, figure.sweep)
    val inner = Arc.about(figure.center, figure.start - out, figure.sweep)
    val line = Polyline(closed = true)
    line.add(outer)
    line.add(Arc.about(figure.end, outer.end, Angle.HALF))
    if (inner.radius > 0) line.add(inner.reversed)
    line.add(Arc.about(figure.start, inner.start, Angle.HALF))
    return line.figures()
}

/** The lines around this pad for each of its shapes, null where there can be none. */
private fun PlacedPad.outsets(outset: Outset): List<List<BoardShape>?> = pad.stack.shapes.map { (key, own) ->
    val layer = if (pad.stack.mode == PadStack.Mode.SAME) pad.layers.copper.firstOrNull() ?: key else key
    val size = size(key)
    val middle = center(key)
    val figures = when (own.kind) {
        PadShape.Kind.CIRCLE -> outset.circle(middle, size.x / 2 + outset.distance)
        PadShape.Kind.RECTANGLE, PadShape.Kind.ROUNDED_RECTANGLE, PadShape.Kind.OVAL -> {
            val radius = when (own.kind) {
                PadShape.Kind.ROUNDED_RECTANGLE -> cornerRadius(own, size)
                PadShape.Kind.OVAL -> minOf(size.x, size.y) / 2
                else -> 0
            }
            val box = Box.ofCorners(middle - size / 2, middle - size / 2 + size).inflated(outset.distance)
            Rectangle(box).copy(cornerRadius = if (outset.hasRoundCorners) max(radius + outset.distance, 0) else 0)
                .takeIf { box.width > 0 && box.height > 0 }?.outline(PAD_ERROR)?.rotated(angle, middle)?.figures()
        }
        else -> null
    }
    figures?.map { BoardShape(pad.id, Graphic(it, Stroke(outset.width ?: 0)), outset.layer ?: layer) }
}

private fun Outset.circle(center: Point, radius: Int): List<Figure>? = when {
    radius <= 0 -> null
    hasRoundCorners -> listOf(Figure.Circle(center, radius))
    else -> rectangle(Box(center.x, center.y, center.x, center.y).inflated(radius), 0)
}

private fun Outset.rectangle(box: Box, cornerRadius: Int): List<Figure>? {
    if (box.width <= 0 || box.height <= 0) return null
    val onGrid = grid?.let {
        Box(
            box.left.floorDiv(it) * it,
            box.top.floorDiv(it) * it,
            -(-box.right).floorDiv(it) * it,
            -(-box.bottom).floorDiv(it) * it,
        )
    } ?: box
    if (cornerRadius <= 0) return listOf(Figure.Rectangle(onGrid.origin, onGrid.end))
    return Rectangle(onGrid).copy(cornerRadius = cornerRadius).outline().figures()
}

/** The segments and arcs of a closed line that has arcs, or the line as a polygon. */
private fun Polyline.figures(): List<Figure> {
    if (arcs.isEmpty()) return listOf(Figure.Polygon(this))
    val segments = (0 until segmentCount).filterNot(::isArcSegment).map(::segment).filter { it.length > 0 }
    return segments.map(Segment::figure) + arcs.filter { it.radius > 0 && it.start != it.end }.map { it.figure() }
}

private fun Segment.figure(): Figure = Figure.Segment(a, b)

private const val PAD_ERROR = Arc.FINE_ERROR
