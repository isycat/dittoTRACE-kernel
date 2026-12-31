package dittotrace.board.project

import dittotrace.board.Barcode
import dittotrace.board.BoardDrawing
import dittotrace.board.BoardShape
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Dimension
import dittotrace.board.Footprint
import dittotrace.drawing.StyledText
import dittotrace.model.Layer

/** This footprint as it comes from a library, with what the board has it take over of [defaults]. */
fun Footprint.styledBy(defaults: BoardDefaults): Footprint {
    val restyled = defaults.restyled
    if (restyled.isEmpty()) return this
    return copy(
        fields = if (Restyled.FIELDS in restyled) fields.map { it.copy(text = it.text.styledBy(defaults)) } else fields,
        drawings = drawings.map { if (it.kind in restyled) it.styledBy(defaults) else it },
    )
}

private val BoardDrawing.kind: Restyled?
    get() = when (this) {
        is BoardText, is BoardTextBox -> Restyled.TEXTS
        is BoardShape -> Restyled.SHAPES.takeIf { !layer.isCopper }
        is Dimension -> Restyled.DIMENSIONS
        is Barcode -> Restyled.BARCODES
        else -> null
    }

private fun BoardDrawing.styledBy(defaults: BoardDefaults): BoardDrawing = when (this) {
    is BoardText -> styledBy(defaults)
    is BoardTextBox -> copy(content = content.styledBy(defaults, layer), drawn = null)
    is BoardShape -> copy(graphic = graphic.copy(stroke = graphic.stroke.copy(width = defaults.line(layer))))
    is Dimension -> copy(
        text = text.styledBy(defaults),
        value = defaults.dimensions.value.copy(prefix = value.prefix, suffix = value.suffix, override = value.override),
        lines = lines.copy(
            width = defaults.line(layer),
            textPlace = defaults.dimensions.textPlace,
            keepsTextAligned = defaults.dimensions.keepsTextAligned,
        ),
    )
    is Barcode -> copy(textHeight = defaults.text(layer).size.y)
    else -> this
}

private fun BoardText.styledBy(defaults: BoardDefaults): BoardText = copy(content = content.styledBy(defaults, layer), drawn = null)

private fun StyledText.styledBy(defaults: BoardDefaults, layer: Layer): StyledText = defaults.text(layer).let {
    copy(
        format = format.copy(
            size = it.size,
            thickness = it.thickness,
            isItalic = it.isItalic,
            isKeptUpright = it.isUpright,
            isMirrored = layer.isBack,
        ),
    )
}
