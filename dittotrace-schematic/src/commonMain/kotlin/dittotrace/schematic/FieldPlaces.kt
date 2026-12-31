package dittotrace.schematic

import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.TextFormat
import dittotrace.drawing.VerticalAlign
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.maths.rounded
import kotlin.math.abs

/** How far the name and the file of a sheet stand off its frame, as shares of the height of their texts. */
private const val NAME_GAP = 0.5
private const val FILE_GAP = 0.4
private const val FRAME_GAP = 4

private const val ITALIC_GAP = 1.5

private fun TextFormat.lies(isUpright: Boolean, side: HorizontalAlign, height: VerticalAlign = vertical) =
    copy(angle = if (isUpright) Angle.QUARTER else Angle.ZERO, horizontal = side, vertical = height)

private fun Field.put(at: Point, format: TextFormat) = copy(at = at, content = content.copy(format = format))

/** This with its name above and its file below, or beside it where all its pins are above and below. */
fun Sheet.withFieldsPlaced(style: DrawingStyle): Sheet {
    val upright = pins.isNotEmpty() && pins.all { it.side == SheetSide.TOP || it.side == SheetSide.BOTTOM }
    val border = ((if (borderWidth > 0) borderWidth else style.lineWidth) / 2.0).rounded() + FRAME_GAP
    fun gap(field: Field, share: Double) = border + (maxOf(field.content.format.size.x, field.content.format.size.y) * share).rounded()
    return copy(
        areFieldsAutoplaced = true,
        fields = fields.map { field ->
            val format = field.content.format
            when (field.kind) {
                FieldKind.SHEET_NAME -> gap(field, NAME_GAP).let { gap ->
                    val place = if (upright) Point(-gap, size.y) else Point(0, -gap)
                    field.put(at + place, format.lies(upright, HorizontalAlign.LEFT, VerticalAlign.BOTTOM))
                }
                FieldKind.SHEET_FILE -> gap(field, FILE_GAP).let { gap ->
                    val place = if (upright) Point(size.x + gap, size.y) else Point(0, size.y + gap)
                    field.put(at + place, format.lies(upright, HorizontalAlign.LEFT, VerticalAlign.TOP))
                }
                else -> field
            }
        },
    )
}

/**
 * This with its fields one below the other: beside the mark of a directive label, and else under the text, or beyond its end for
 * the pages that a global label is on. [length] is that of the label's body. Without it, those pages stay as far away as they are.
 */
fun Label.withFieldsPlaced(style: DrawingStyle, length: Int? = null): Label {
    val fields = if (kind == Label.Kind.DIRECTIVE) fieldsBesideMark(style) else fieldsUnderText(style, length)
    return copy(fields = fields, areFieldsAutoplaced = true)
}

private fun Label.fieldsBesideMark(style: DrawingStyle): List<Field> {
    val gap = textOffset(style).let { if (content.format.isItalic) (it * ITALIC_GAP).rounded() else it }
    val mark = if (shape == LabelShape.DIAMOND || shape == LabelShape.RECTANGLE) 2 * DIRECTIVE_MARK else DIRECTIVE_MARK
    val along = mark + gap
    var from = pinLength
    return fields.map { field ->
        if (field.text.isEmpty()) return@map field
        val place = when (spin) {
            Spin.LEFT -> Point(along, from)
            Spin.UP -> Point(-from, -along)
            Spin.RIGHT -> Point(along, -from)
            Spin.BOTTOM -> Point(from, -along)
        }
        from -= field.content.format.size.y + gap
        field.put(at + place, field.content.format.lies(spin == Spin.UP || spin == Spin.BOTTOM, HorizontalAlign.LEFT))
    }
}

private fun Label.fieldsUnderText(style: DrawingStyle, length: Int?): List<Field> {
    val gap = 2 * textOffset(style)
    val upright = spin == Spin.UP || spin == Spin.BOTTOM
    val side = if (spin == Spin.LEFT || spin == Spin.BOTTOM) HorizontalAlign.RIGHT else HorizontalAlign.LEFT
    val pen = content.format.penWidth(style.lineWidth)
    var down = content.format.size.y / 2 + if (kind == Label.Kind.GLOBAL) gap + pen + gap else 0
    return fields.map { field ->
        val height = field.content.format.size.y
        val place = if (field.kind == FieldKind.INTERSHEET_REFERENCES) {
            down += height + gap
            val along = if (length == null) (field.at - at).let { abs(it.x) + abs(it.y) } else length + gap
            when (spin) {
                Spin.LEFT -> Point(-along, 0)
                Spin.UP -> Point(0, -along)
                Spin.RIGHT -> Point(along, 0)
                Spin.BOTTOM -> Point(0, along)
            }
        } else {
            (down + height / 2).let { if (upright) Point(it, 0) else Point(0, it) }
        }
        field.put(at + place, field.content.format.lies(upright, side))
    }
}
