package dittotrace.schematic.editing

import dittotrace.schematic.FieldKind
import dittotrace.schematic.Label
import dittotrace.schematic.Note
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.Symbol
import dittotrace.schematic.TextBox
import dittotrace.schematic.TextTable
import dittotrace.schematic.Field as SchematicField

/** A text in an item of a sheet: the text of it, or that of one of its fields, sheet pins or cells, by its number there. */
data class TextSpot(val kind: Kind, val index: Int = 0) {
    enum class Kind { TEXT, FIELD, SHEET_PIN, CELL }
}

/** The fields of this, which has some only if it is a symbol, a sheet or a label. */
internal val SchematicItem.ownFields: List<SchematicField> get() = when (this) {
    is Symbol -> fields
    is Sheet -> fields
    is Label -> fields
    else -> emptyList()
}

/** All texts that this item is written with, as they are in its file. */
internal fun SchematicItem.texts(): List<Pair<TextSpot, String>> {
    val own = when (this) {
        is Label -> listOf(TextSpot(TextSpot.Kind.TEXT) to text)
        is Note -> listOf(TextSpot(TextSpot.Kind.TEXT) to content.text)
        is TextBox -> listOf(TextSpot(TextSpot.Kind.TEXT) to box.content.text)
        is TextTable -> cells.mapIndexed { i, cell -> TextSpot(TextSpot.Kind.CELL, i) to cell.box.content.text }
        is Sheet -> pins.mapIndexed { i, pin -> TextSpot(TextSpot.Kind.SHEET_PIN, i) to pin.name }
        else -> emptyList()
    }
    return own + ownFields.mapIndexed { i, field -> TextSpot(TextSpot.Kind.FIELD, i) to field.text }
}

/** This item with [text] at [spot]. */
internal fun SchematicItem.withText(spot: TextSpot, text: String): SchematicItem = when (spot.kind) {
    TextSpot.Kind.FIELD -> withFields(ownFields.mapIndexed { i, field -> if (i == spot.index) field.withText(text) else field })
    TextSpot.Kind.SHEET_PIN -> (this as Sheet).copy(
        pins = pins.mapIndexed { i, pin -> if (i == spot.index) pin.copy(content = pin.content.copy(text = text)) else pin },
    )
    TextSpot.Kind.CELL -> (this as TextTable).copy(
        cells = cells.mapIndexed { i, cell ->
            if (i == spot.index) cell.copy(box = cell.box.copy(content = cell.box.content.copy(text = text))) else cell
        },
    )
    TextSpot.Kind.TEXT -> when (this) {
        is Label -> copy(content = content.copy(text = text))
        is Note -> copy(content = content.copy(text = text))
        is TextBox -> copy(box = box.copy(content = box.content.copy(text = text)))
        else -> this
    }
}

private fun SchematicItem.withFields(fields: List<SchematicField>): SchematicItem = when (this) {
    is Symbol -> copy(fields = fields)
    is Sheet -> copy(fields = fields)
    is Label -> copy(fields = fields)
    else -> this
}

/** What kind of field is at [spot], or null where that is no field. */
internal fun SchematicItem.fieldKind(spot: TextSpot): FieldKind? =
    if (spot.kind == TextSpot.Kind.FIELD) ownFields.getOrNull(spot.index)?.kind else null
