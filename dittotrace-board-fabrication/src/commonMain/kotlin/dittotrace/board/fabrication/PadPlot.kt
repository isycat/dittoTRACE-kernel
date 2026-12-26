package dittotrace.board.fabrication

import dittotrace.board.Pad
import dittotrace.board.PadPrimitive
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.PlacedPad
import dittotrace.board.view.PadItem
import dittotrace.drawing.Figure
import dittotrace.geometry.Angle
import dittotrace.geometry.ChamferedCorners
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Transform
import dittotrace.geometry.inflateWithCorridors
import dittotrace.gerber.ApertureFunction
import dittotrace.gerber.FlashedShape
import dittotrace.gerber.ItemAttributes
import dittotrace.gerber.PinName
import dittotrace.model.Layer

/** Puts the pads of a layer into its file. */
internal class PadPlot(private val desk: LayerDesk) {
    private val layer = desk.layer

    fun draw(pad: PadItem) {
        if (layer !in pad.layers || (layer.isCopper && !hasCopper(pad))) return
        val margin = when {
            layer.isSolderMask -> desk.margins.mask(pad, layer).let { Point(it, it) }
            layer.isPaste -> desk.margins.paste(pad, layer)
            else -> Point.ZERO
        }
        shape(pad.placed, margin)?.let { desk.writer.flash(it, pad.placed.center(layer), attributes(pad)) }
    }

    private val Layer.isPaste: Boolean get() = this == Layer.FRONT_PASTE || this == Layer.BACK_PASTE

    private fun hasCopper(pad: PadItem): Boolean = when (pad.item.kind) {
        Pad.Kind.PLATED_HOLE -> desk.facts.connectivity.value.hasRing(pad.key, layer)
        Pad.Kind.HOLE -> !pad.placed.isEatenByHole(layer) && !isAsLargeAsHole(pad.item)
        else -> true
    }

    private fun isAsLargeAsHole(pad: Pad): Boolean {
        val shape = pad.stack.shape(layer)
        val isRound = shape.kind == PadShape.Kind.CIRCLE || shape.kind == PadShape.Kind.OVAL
        return isRound && shape.size == pad.stack.drill?.size
    }

    /** The shape of [pad] with [margin] more on each side, or null where that leaves nothing. */
    private fun shape(pad: PlacedPad, margin: Point): FlashedShape? {
        val own = pad.pad.stack.shape(layer)
        val size = pad.size(layer) + margin * 2
        val angle = pad.angle
        if (own.kind != PadShape.Kind.CUSTOM && (size.x <= 0 || size.y <= 0)) return null
        return when (own.kind) {
            PadShape.Kind.CIRCLE -> FlashedShape.Circle(size.x)
            PadShape.Kind.OVAL -> FlashedShape.Oval(size, angle)
            PadShape.Kind.RECTANGLE ->
                if (margin.x > 0) FlashedShape.RoundedRectangle(size, margin.x, angle) else FlashedShape.Rectangle(size, angle)
            PadShape.Kind.ROUNDED_RECTANGLE -> FlashedShape.RoundedRectangle(size, radius(pad, own, margin), angle)
            PadShape.Kind.TRAPEZOID ->
                if (margin.x == 0) FlashedShape.Trapezoid(corners(own), angle) else area(pad, grown(pad, margin.x), Point.ZERO)
            PadShape.Kind.CHAMFERED_RECTANGLE -> chamfered(pad, margin)
            PadShape.Kind.CUSTOM -> {
                val anchor = if (margin.x < 0) Point(maxOf(0, size.x), maxOf(0, size.y)) else own.size
                area(pad, grown(pad, margin.x), anchor)
            }
        }
    }

    private fun radius(pad: PlacedPad, own: PadShape, margin: Point): Int =
        if (margin.x == margin.y) maxOf(0, pad.cornerRadius(own, own.size) + margin.x) else pad.cornerRadius(own, own.size + margin * 2)

    private fun corners(own: PadShape): List<Point> {
        val half = own.size / 2
        val delta = own.delta / 2
        return listOf(
            Point(-half.x - delta.y, half.y + delta.x),
            Point(half.x + delta.y, half.y - delta.x),
            Point(half.x - delta.y, -half.y + delta.x),
            Point(-half.x + delta.y, -half.y - delta.x),
        )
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

    /** The copper about its own middle and not turned. */
    private fun upright(pad: PlacedPad): PolygonSet = pad.upright(layer).area(layer, 0, desk.error, ErrorSide.INSIDE)

    private fun grown(pad: PlacedPad, margin: Int): PolygonSet =
        upright(pad).also { it.inflateWithCorridors(margin, CornerStyle.ROUNDED, desk.error) }

    /** This pad where it is, with another [shape] on all layers. */
    private fun PlacedPad.withShape(shape: PadShape) =
        PlacedPad(pad.copy(at = at, angle = angle, stack = PadStack(shape, pad.stack.drill)), Transform())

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
        val area = pad.withShape(shape).area(layer, 0, desk.error, ErrorSide.INSIDE)
        return if (area.isEmpty()) null else FlashedShape.Area(area, pad.angle)
    }

    private fun attributes(pad: PadItem): ItemAttributes {
        val part = pad.footprint?.reference.orEmpty()
        if (!layer.isCopper) return ItemAttributes(part = part)
        val own = pad.item
        val net = when {
            own.kind == Pad.Kind.HOLE || own.number.isEmpty() -> desk.netName(pad)
            else -> desk.netName(pad).ifEmpty { ItemAttributes.NOT_CONNECTED }
        }
        val pin = if (layer.isOuterCopper) PinName(part, own.number, if (own.number.isEmpty()) "" else own.pinName) else null
        return ItemAttributes(function(own), pin, net, part)
    }

    private fun function(pad: Pad): ApertureFunction = when {
        pad.kind == Pad.Kind.HOLE -> ApertureFunction.WASHER_PAD
        else -> ofRole(pad.role) ?: ofKind(pad.kind)
    }

    private fun ofRole(role: Pad.Role?): ApertureFunction? = when (role) {
        Pad.Role.BGA -> ApertureFunction.BGA_PAD.takeIf { layer.isOuterCopper }
        Pad.Role.TEST_POINT -> ApertureFunction.TEST_PAD.takeIf { layer.isOuterCopper }
        Pad.Role.GLOBAL_FIDUCIAL -> ApertureFunction.GLOBAL_FIDUCIAL
        Pad.Role.LOCAL_FIDUCIAL -> ApertureFunction.LOCAL_FIDUCIAL
        Pad.Role.HEAT_SINK -> ApertureFunction.HEAT_SINK_PAD
        Pad.Role.CASTELLATED -> ApertureFunction.CASTELLATED_PAD
        Pad.Role.MECHANICAL, Pad.Role.PRESS_FIT, null -> null
    }

    private fun ofKind(kind: Pad.Kind): ApertureFunction = when {
        kind == Pad.Kind.PLATED_HOLE -> ApertureFunction.COMPONENT_PAD
        kind == Pad.Kind.EDGE_CONNECTOR && layer.isOuterCopper -> ApertureFunction.CONNECTOR_PAD
        kind == Pad.Kind.SURFACE && layer.isOuterCopper -> ApertureFunction.SURFACE_PAD
        else -> ApertureFunction.CONDUCTOR
    }
}
