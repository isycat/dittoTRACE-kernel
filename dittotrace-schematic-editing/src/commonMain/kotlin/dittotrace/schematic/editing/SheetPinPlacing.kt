package dittotrace.schematic.editing

import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Point
import dittotrace.maths.rounded
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.schematic.Label
import dittotrace.schematic.LabelShape
import dittotrace.schematic.Schematic
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetPin
import dittotrace.schematic.SheetSide
import dittotrace.schematic.on

/** The hierarchical labels of the file that [sheet] shows, on the sheet in the file at [path], which it has no pins for yet. */
fun Schematic.labelsWithoutPin(sheet: Sheet, path: String): List<Label> {
    val names = sheet.pins.mapTo(HashSet()) { it.name }
    return files[settings.pathOf(sheet.fileName, path)]?.items?.items.orEmpty().filterIsInstance<Label>()
        .filter { it.kind == Label.Kind.HIERARCHICAL && names.add(it.text) }
}

/**
 * Gives a sheet a pin for each of the hierarchical labels in its file that has none: outputs on the right and all others on the left,
 * below those that are there. The sheet grows down where they need it.
 */
data class AddSheetPins(override val path: String, val item: Int, override val seed: Uuid, val textSize: Int = DEFAULT_SIZE) :
    SheetCommand {
    override val name get() = "Auto-place Sheet Pins"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        draft.refusal(listOf(item))?.let { return it }
        val sheet = draft[item] as? Sheet ?: return Outcome.Refused("The item is not a sheet", listOf(item))
        val (right, left) = schematic.labelsWithoutPin(sheet, path).sortedBy { it.text }.partition { it.shape == LabelShape.OUTPUT }
        if (left.isEmpty() && right.isEmpty()) return Outcome.Refused("There are no labels without a pin", listOf(item))
        val pitch = (maxOf(textSize * 2, 2 * GRID) / GRID.toDouble()).rounded() * GRID
        fun lowest(side: SheetSide) =
            sheet.pins.filter { it.side == side }.maxOfOrNull { it.at.y }?.let { maxOf(it, sheet.at.y) } ?: sheet.at.y
        val bottom = maxOf(lowest(SheetSide.LEFT) + left.size * pitch, lowest(SheetSide.RIGHT) + right.size * pitch) + pitch
        val sized = if (bottom <= sheet.at.y + sheet.size.y) sheet else sheet.grownTo(bottom, schematic)
        val added = listOf(SheetSide.LEFT to left, SheetSide.RIGHT to right).flatMap { (side, labels) ->
            val start = (lowest(side) / GRID.toDouble()).rounded() * GRID
            labels.mapIndexed { i, label -> draft.pinFor(label, side, sized.onEdge(Point(0, start + (i + 1) * pitch), side)) }
        }
        if (sized !== sheet) draft.moveSheetPins(item, sized, WireMoves())
        draft[item] = sized.copy(pins = sized.pins + added)
        draft.settle(listOf(item))
        return null
    }

    private fun Sheet.grownTo(bottom: Int, schematic: Schematic): Sheet {
        val grown = copy(size = Point(size.x, bottom - at.y))
        val placed = if (areFieldsAutoplaced) schematic.viewOf(path)?.withFieldsPlaced(grown) ?: grown else grown
        return placed.copy(pins = pins.map { if (it.side == SheetSide.BOTTOM) it.copy(at = grown.onEdge(it.at, it.side)) else it })
    }

    private fun SheetDraft.pinFor(label: Label, side: SheetSide, at: Point): SheetPin {
        val format = SheetSide.LEFT.spin.applyTo(TextFormat(Point(textSize, textSize)))
        return SheetPin(newId(), StyledText(label.text, format), at, SheetSide.LEFT, label.shape).on(side)
    }

    private companion object {
        const val GRID = 12_700
        const val DEFAULT_SIZE = 12_700
    }
}
