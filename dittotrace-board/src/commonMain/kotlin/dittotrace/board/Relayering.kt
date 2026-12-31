package dittotrace.board

import dittotrace.model.Layer
import dittotrace.model.LayerSet

/** Says which layer comes in the place of another; null where none does. */
typealias LayerChange = (Layer) -> Layer?

/** The layers that come in the place of these. */
fun LayerSet.changed(change: LayerChange): LayerSet = LayerSet.of(mapNotNull(change))

/**
 * This item on the layers that [change] says. Null where it is left on none, and for a via that loses one of its ends.
 * A footprint stays on its side of the board and loses what is on layers that nothing takes the place of.
 */
fun BoardItem.relayered(change: LayerChange): BoardItem? = when (this) {
    is TrackSegment -> change(layer)?.let { copy(layer = it) }
    is TrackArc -> change(layer)?.let { copy(layer = it) }
    is Via -> relayered(change)
    is Pad -> layers.changed(change).takeIf { it.isNotEmpty() }?.let { layers ->
        copy(stack = stack.relayered(change), layers = layers, zoneLayers = zoneLayers?.changed(change))
    }
    is Zone -> relayered(change)
    is ReferencePoint -> change(layer)?.let { copy(layer = it) }
    is Generator -> relayered(change)
    is BoardDrawing -> relayered(change)
    is Footprint -> copy(
        fields = fields.map { field -> field.copy(text = field.text.run { copy(layer = change(layer) ?: layer) }) },
        pads = pads.mapNotNull { it.relayered(change) as Pad? },
        drawings = drawings.mapNotNull { it.relayered(change) },
        points = points.mapNotNull { it.relayered(change) as ReferencePoint? },
        zones = zones.mapNotNull { it.relayered(change) },
    )
    is Group, is Constraint -> this
}

private fun Via.relayered(change: LayerChange): Via? {
    val first = change(first) ?: return null
    val last = change(last) ?: return null
    return copy(stack = stack.relayered(change), first = first, last = last, zoneLayers = zoneLayers?.changed(change))
}

private fun PadStack.relayered(change: LayerChange): PadStack {
    fun Drill.changed() = copy(first = change(first) ?: first, last = change(last) ?: last)
    val changed = if (mode != PadStack.Mode.PER_LAYER) {
        shapes
    } else {
        // The shape of the front stands for all layers that have none of their own.
        mapOf(Layer.FRONT_COPPER to main) + shapes.entries.mapNotNull { (layer, shape) -> change(layer)?.let { it to shape } }
    }
    return copy(shapes = changed, drill = drill?.changed(), secondDrill = secondDrill?.changed(), thirdDrill = thirdDrill?.changed())
}

private fun <T> Map<Layer, T>.changed(change: LayerChange): Map<Layer, T> =
    entries.mapNotNull { (layer, value) -> change(layer)?.let { it to value } }.toMap()

private fun Zone.relayered(change: LayerChange): Zone? = layers.changed(change).takeIf { it.isNotEmpty() }?.let {
    copy(layers = it, hatchOffsets = hatchOffsets.changed(change), fills = fills.changed(change))
}

private fun Generator.relayered(change: LayerChange): Generator? = change(layer)?.let { own ->
    copy(
        layer = own,
        values = values.mapValues { (name, value) ->
            val named = if (value is Generator.Text && name in Generator.LAYERS) Layer.ofFileName(value.text) else Layer.UNDEFINED
            if (named == Layer.UNDEFINED) value else Generator.Text((change(named) ?: named).fileName)
        },
    )
}

private fun TableBody.on(layer: Layer): TableBody = copy(cells = cells.map { it.copy(box = it.box.copy(layer = layer)) })

private fun BoardDrawing.relayered(change: LayerChange): BoardDrawing? = when (this) {
    is LocalGrid -> this
    is LayerItem -> change(layer)?.let { on(it) }
}

private fun BoardDrawing.on(layer: Layer): BoardDrawing = when (this) {
    is BoardShape -> copy(layer = layer)
    is BoardText -> copy(layer = layer)
    is BoardTextBox -> copy(layer = layer)
    is BoardTable -> copy(layer = layer, body = body.on(layer))
    is GeneratedTable -> copy(layer = layer, body = body.on(layer))
    is Dimension -> copy(text = text.copy(layer = layer))
    is BoardPicture -> copy(layer = layer)
    is Barcode -> copy(layer = layer)
    is AlignmentTarget -> copy(layer = layer)
    is DrillMap -> copy(layer = layer)
    is LocalGrid -> this
}
