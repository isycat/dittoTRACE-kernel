package dittotrace.board.fabrication

import dittotrace.board.PadPrimitive
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.PlacedPad
import dittotrace.drawing.Figure
import dittotrace.geometry.ChamferedCorners
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Transform
import dittotrace.geometry.inflateWithCorridors
import dittotrace.gerber.FlashedShape
import dittotrace.model.Layer

/** The shapes that pads have on [layer], larger or smaller by a margin. Curves are off by [error] at most. */
internal class PadOutlines(private val layer: Layer, private val error: Int) {
    /** The shape of [pad] with [margin] more on each side, or null where that leaves nothing. */
    fun flashed(pad: PlacedPad, margin: Point): FlashedShape? {
        val own = pad.pad.stack.shape(layer)
        val size = pad.size(layer) + margin * 2
        val angle = pad.angle
        if (own.kind != PadShape.Kind.CUSTOM && (size.x <= 0 || size.y <= 0)) return null
        return when (own.kind) {
            PadShape.Kind.CIRCLE -> FlashedShape.Circle(size.x)
            PadShape.Kind.OVAL -> FlashedShape.Oval(size, angle)
            PadShape.Kind.RECTANGLE ->
                if (margin.x > 0) FlashedShape.RoundedRectangle(size, margin.x, angle) else FlashedShape.Rectangle(size, angle)
            PadShape.Kind.ROUNDED_RECTANGLE -> FlashedShape.RoundedRectangle(size, radius(pad, margin), angle)
            PadShape.Kind.TRAPEZOID ->
                if (margin.x == 0) FlashedShape.Trapezoid(corners(pad), angle) else area(pad, grown(pad, margin.x), Point.ZERO)
            PadShape.Kind.CHAMFERED_RECTANGLE -> chamfered(pad, margin)
            PadShape.Kind.CUSTOM -> {
                val anchor = if (margin.x < 0) Point(maxOf(0, size.x), maxOf(0, size.y)) else own.size
                area(pad, grown(pad, margin.x), anchor)
            }
        }
    }

    private fun chamfered(pad: PlacedPad, margin: Point): FlashedShape? {
        val own = pad.pad.stack.shape(layer)
        val size = own.size + margin * 2
        if (margin.x <= 0) {
            val cut = ChamferedCorners(
                topLeft = PadShape.Corner.TOP_LEFT in own.chamfered,
                topRight = PadShape.Corner.TOP_RIGHT in own.chamfered,
                bottomRight = PadShape.Corner.BOTTOM_RIGHT in own.chamfered,
                bottomLeft = PadShape.Corner.BOTTOM_LEFT in own.chamfered,
            )
            return FlashedShape.ChamferedRectangle(size, pad.cornerRadius(own, size), own.chamferRatio, cut, pad.angle)
        }
        val outline = if (margin.x == margin.y) grown(pad, margin.x) else upright(pad.withShape(own.copy(size = size)))
        return area(pad, outline, Point.ZERO)
    }

    /** The [outline] and the anchor of a custom pad, which stays as large as [anchor], put where [pad] is. */
    private fun area(pad: PlacedPad, outline: PolygonSet, anchor: Point): FlashedShape? {
        val own = pad.pad.stack.shape(layer)
        val shape = PadShape(
            PadShape.Kind.CUSTOM,
            anchor,
            own.offset,
            anchor = if (own.kind == PadShape.Kind.CUSTOM) own.anchor else PadShape.Kind.CIRCLE,
            primitives = outline.polygons.map { PadPrimitive(Figure.Polygon(it.outline), isFilled = true) },
        )
        val area = pad.withShape(shape).area(layer, 0, error, ErrorSide.INSIDE)
        return if (area.isEmpty()) null else FlashedShape.Area(area, pad.angle)
    }

    /** The copper about its own middle and not turned. */
    private fun upright(pad: PlacedPad): PolygonSet = pad.upright(layer).area(layer, 0, error, ErrorSide.INSIDE)

    /** [upright] with [margin] more on every side. */
    private fun grown(pad: PlacedPad, margin: Int): PolygonSet =
        upright(pad).also { it.inflateWithCorridors(margin, CornerStyle.ROUNDED, error) }

    /** The corners of a trapezoid about its middle and not turned. */
    private fun corners(pad: PlacedPad): List<Point> {
        val own = pad.pad.stack.shape(layer)
        val half = own.size / 2
        val delta = own.delta / 2
        return listOf(
            Point(-half.x - delta.y, half.y + delta.x),
            Point(half.x + delta.y, half.y - delta.x),
            Point(half.x - delta.y, -half.y + delta.x),
            Point(-half.x + delta.y, -half.y - delta.x),
        )
    }

    /** The radius of the corners of a rounded rectangle with [margin] more on each side. */
    private fun radius(pad: PlacedPad, margin: Point): Int {
        val own = pad.pad.stack.shape(layer)
        return if (margin.x == margin.y) {
            maxOf(0, pad.cornerRadius(own, own.size) + margin.x)
        } else {
            pad.cornerRadius(own, own.size + margin * 2)
        }
    }
}

/** This pad where it is, with another [shape] on all layers. */
private fun PlacedPad.withShape(shape: PadShape): PlacedPad =
    PlacedPad(pad.copy(at = at, angle = angle, stack = PadStack(shape, pad.stack.drill)), Transform())
