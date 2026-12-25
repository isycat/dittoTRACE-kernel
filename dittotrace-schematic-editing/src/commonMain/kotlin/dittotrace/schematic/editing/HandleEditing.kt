package dittotrace.schematic.editing

import dittotrace.drawing.Figure
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
import dittotrace.geometry.insert
import dittotrace.geometry.remove
import dittotrace.geometry.squaredDistanceTo
import dittotrace.handles.ArcHold
import dittotrace.handles.HandleId
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.schematic.Drawing
import dittotrace.schematic.Line
import dittotrace.schematic.RuleArea
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.TextTable
import dittotrace.schematic.isWired
import dittotrace.schematic.view.SheetView

/**
 * Brings a handle of an item to a point, or as near to it as the item can go. Lines that are only drawn take along the ends of
 * others that they meet, and sheets take along the wires and crosses at their pins.
 */
data class MoveHandle(
    override val path: String,
    val item: Int,
    val handle: HandleId,
    val to: Point,
    override val seed: Uuid,
    val hold: ArcHold = ArcHold.CENTER,
    val wires: WireMoves = WireMoves(WirePull.STRAIGHT),
) : SheetCommand {
    override val name get() = "Move Point"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        draft.refusal(listOf(item))?.let { return it }
        val view = schematic.viewOf(path) ?: return Outcome.Refused("No sheet shows $path")
        val handles = view.handles(item, hold)
        if (handles == null || handles.all.none { it.id == handle }) return Outcome.Refused("The item has no such handle", listOf(item))
        val before = draft[item]
        val after = handles.moved(handle, to)
        if (before is Sheet && after is Sheet) {
            val placed = if (after.areFieldsAutoplaced && after.size != before.size) view.withFieldsPlaced(after) else after
            for ((old, new) in before.pins zip placed.pins) draft.moveCross(old.at, new.at, setOf(item))
            draft.moveSheetPins(item, placed, wires)
        } else {
            draft[item] = after
            if (before is Line && after is Line) {
                draft.moveDrawnEnds(view, before.start, after.start)
                draft.moveDrawnEnds(view, before.end, after.end)
            }
        }
        return null
    }

    private fun SheetDraft.moveDrawnEnds(view: SheetView, from: Point, to: Point) {
        if (from == to) return
        for (handle in view.near(Box(from.x, from.y, from.x, from.y))) {
            val line = get(handle) as? Line ?: continue
            if (handle == item || line.isWired || line.isLocked) continue
            if (line.start == from) {
                set(handle, line.copy(start = to))
            } else if (line.end == from) {
                set(handle, line.copy(end = to))
            }
        }
    }
}

/** Gives the columns and rows of a table other sizes. */
data class ResizeTable(
    override val path: String,
    val item: Int,
    val columnWidths: List<Int>,
    val rowHeights: List<Int>,
    override val seed: Uuid,
) : SheetCommand {
    override val name get() = "Resize Table"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        draft.refusal(listOf(item))?.let { return it }
        val table = draft[item] as? TextTable ?: return Outcome.Refused("The item is not a table", listOf(item))
        if (columnWidths.size != table.columnCount || rowHeights.size != table.rowCount) {
            return Outcome.Refused("The table has other columns and rows", listOf(item))
        }
        if ((columnWidths + rowHeights).any { it <= 0 }) return Outcome.Refused("A column or row has no size", listOf(item))
        draft[item] = table.withSizes(columnWidths, rowHeights)
        return null
    }
}

/** Puts a corner at [at] into the side of an outline or of lines that is nearest to it. */
data class AddCorner(override val path: String, val item: Int, val at: Point, override val seed: Uuid) : SheetCommand {
    override val name get() = "Add Corner"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        draft.refusal(listOf(item))?.let { return it }
        val line = draft[item].corners ?: return Outcome.Refused("The item has no corners", listOf(item))
        val side = (0..<line.segmentCount).minByOrNull { line.segment(it).nearestPoint(at).squaredDistanceTo(at) }
            ?: return Outcome.Refused("The item has no sides", listOf(item))
        draft[item] = draft[item].with(line.copy().also { if (side == line.lastIndex) it.add(at) else it.insert(side + 1, at) })
        return null
    }
}

/** Takes a corner out of an outline, which keeps at least three, or of lines that are only drawn, which keep two. */
data class RemoveCorner(override val path: String, val item: Int, val corner: Int, override val seed: Uuid) : SheetCommand {
    override val name get() = "Remove Corner"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        draft.refusal(listOf(item))?.let { return it }
        val line =
            draft[item].corners?.takeIf { corner in it.indices } ?: return Outcome.Refused("The item has no such corner", listOf(item))
        val least = if (draft[item] is RuleArea) 3 else 2
        if (line.size <= least) return Outcome.Refused("The item has no corner to spare", listOf(item))
        draft[item] = draft[item].with(line.copy().also { it.remove(corner) })
        return null
    }
}

private val SchematicItem.corners: Polyline? get() = when (this) {
    is Drawing -> graphic.figure as? Figure.Polygon
    is RuleArea -> outline
    else -> null
}?.line

private fun SchematicItem.with(corners: Polyline): SchematicItem = when (this) {
    is Drawing -> copy(graphic = graphic.copy(figure = Figure.Polygon(corners)))
    is RuleArea -> copy(graphic = graphic.copy(figure = Figure.Polygon(corners)))
    else -> this
}
