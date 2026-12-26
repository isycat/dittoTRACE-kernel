package dittotrace.board.fabrication

import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.view.PadItem
import dittotrace.gerber.ApertureFunction
import dittotrace.gerber.ItemAttributes
import dittotrace.gerber.PinName

/** Puts the pads of a layer into its file. */
internal class PadPlot(private val desk: LayerDesk) {
    private val layer = desk.layer

    fun draw(pad: PadItem) {
        if (layer !in pad.layers || (layer.isCopper && !hasCopper(pad))) return
        val margin = desk.margins.around(pad, layer)
        PadOutlines(layer, desk.error).flashed(pad.placed, margin)?.let { desk.writer.flash(it, pad.placed.center(layer), attributes(pad)) }
    }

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

    private fun attributes(pad: PadItem): ItemAttributes {
        val part = pad.footprint?.reference.orEmpty()
        if (!layer.isCopper) return ItemAttributes(part = part)
        val own = pad.item
        val net = when {
            own.kind == Pad.Kind.HOLE || own.number.isEmpty() -> desk.netName(pad)
            else -> desk.netName(pad).ifEmpty { ItemAttributes.NOT_CONNECTED }
        }
        val pin = if (layer.isOuterCopper) PinName(part, own.number, if (own.number.isEmpty()) "" else own.pinName) else null
        return ItemAttributes(function(own), pin, net, part.takeIf { pin == null })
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
