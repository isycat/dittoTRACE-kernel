package dittotrace.schematic.editing

import dittotrace.drawing.Figure
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.handles.ArcHold
import dittotrace.handles.BoxHandles
import dittotrace.handles.Handle
import dittotrace.handles.HandleId
import dittotrace.handles.ItemHandles
import dittotrace.handles.PictureHandles
import dittotrace.handles.TurnedBox
import dittotrace.handles.handles
import dittotrace.handles.within
import dittotrace.schematic.Drawing
import dittotrace.schematic.Line
import dittotrace.schematic.Picture
import dittotrace.schematic.RuleArea
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetPin
import dittotrace.schematic.SheetSide
import dittotrace.schematic.TextBox
import dittotrace.schematic.TextBoxContent
import dittotrace.schematic.TextOwner
import dittotrace.schematic.TextTable
import dittotrace.schematic.extent
import dittotrace.schematic.isWired
import dittotrace.schematic.view.SheetView
import dittotrace.schematic.view.leastSize
import dittotrace.schematic.view.size

/** The least length of a side, a thousandth of an inch. */
private const val LEAST_SIDE = 254

/** The handles of the item [handle], null where it has none. Those of tables are at their cells. */
fun SheetView.handles(handle: Int, hold: ArcHold = ArcHold.CENTER): ItemHandles<SchematicItem>? = when (val item = file.items[handle]) {
    is Drawing -> item.graphic.figure.handles(LEAST_SIDE, hold) { item.copy(graphic = item.graphic.copy(figure = it)) }
    is RuleArea -> item.outline.handles(LEAST_SIDE) { item.copy(graphic = item.graphic.copy(figure = it)) }
    is Line -> if (item.isWired) {
        null
    } else {
        Figure.Segment(item.start, item.end).handles(LEAST_SIDE) {
            it as Figure.Segment
            item.copy(start = it.start, end = it.end)
        }
    }
    is TextBox -> BoxHandles(
        TurnedBox(item.box.box, LEAST_SIDE),
        item.box.leastSize(texts.shown(item.box.content.text, TextOwner.OfSheet(place)), texts.fonts),
    ) { frame ->
        item.copy(box = item.box.within(frame.box))
    }
    is Picture -> if (item.size.x <= 0 ||
        item.size.y <= 0
    ) {
        null
    } else {
        PictureHandles(item.at, item.size, item.rotation, LEAST_SIDE) { at, rotation, ratio ->
            item.copy(at = at, rotation = rotation, scale = item.scale * ratio)
        }
    }
    is Sheet -> FrameHandles(item) { pin -> extent(pin, schematic.settings.style) }
    else -> null
}

private fun TextBoxContent.within(box: Box): TextBoxContent {
    val frame = Figure.Rectangle(start, end).within(box)
    return copy(start = frame.start, end = frame.end)
}

/** The corners and sides of a sheet, which keeps room for its pins. These stay where they are as far as its sides let them. */
private class FrameHandles(private val sheet: Sheet, private val extentOf: (SheetPin) -> Box) : ItemHandles<Sheet> {
    private val frame = TurnedBox(sheet.box, LEAST_SIDE)

    override val all: List<Handle> get() = frame.corners.let { corners ->
        corners.mapIndexed { i, at -> Handle(HandleId(i), at) } +
            corners.indices.map { Handle(HandleId(it, isSide = true), Segment(corners[it], corners[(it + 1) % corners.size]).center) }
    }

    override fun moved(id: HandleId, to: Point): Sheet = framed(
        if (id.isSide) frame.withSide(id.index, to, roomFor(setOf(id))) else frame.withCorner(id.index, to, roomFor(setOf(id))),
    )

    override fun shifted(ids: Set<HandleId>, way: Point): Sheet = framed(frame.shifted(ids, way, roomFor(ids)))

    private fun framed(new: TurnedBox): Sheet {
        val at = Point(new.box.left, new.box.top)
        val sized = sheet.copy(
            at = at,
            size = Point(new.box.width.toInt(), new.box.height.toInt()),
            fields = sheet.fields.map { it.copy(at = it.at + (at - sheet.at)) },
        )
        return sized.copy(pins = sheet.pins.map { pin -> pin.copy(at = sized.onEdge(pin.at.within(new.box), pin.side)) })
    }

    private fun Point.within(box: Box) = Point(x.coerceIn(box.left, box.right), y.coerceIn(box.top, box.bottom))

    /** How wide and high the sheet has to be to go around its pins, measured from the sides that stay when the handles [ids] are moved. */
    private fun roomFor(ids: Set<HandleId>): Point {
        val sides = ids.flatMapTo(HashSet()) { if (it.isSide) listOf(it.index) else TurnedBox.sidesAt(it.index) }
        val box = sheet.box
        val across = sheet.pins.filter { it.side == SheetSide.TOP || it.side == SheetSide.BOTTOM }.map(extentOf)
        val down = sheet.pins.filter { it.side == SheetSide.LEFT || it.side == SheetSide.RIGHT }.map(extentOf)
        val width = when {
            across.isEmpty() -> 0
            TurnedBox.LEFT in sides -> box.right - gridBefore(across.minOf { it.left })
            else -> gridAfter(across.maxOf { it.right }) - box.left
        }
        val height = when {
            down.isEmpty() -> 0
            TurnedBox.TOP in sides -> box.bottom - gridBefore(down.minOf { it.top })
            else -> gridAfter(down.maxOf { it.bottom }) - box.top
        }
        return Point(maxOf(width, LEAST_WIDTH), maxOf(height, LEAST_HEIGHT))
    }

    private fun gridBefore(x: Int) = (x - 1).floorDiv(GRID) * GRID

    private fun gridAfter(x: Int) = (x.floorDiv(GRID) + 1) * GRID

    private companion object {
        const val GRID = 12_700
        const val LEAST_WIDTH = 127_000
        const val LEAST_HEIGHT = 38_100
    }
}

/** This table with its columns and rows as wide and high as said, from its first cell on. */
fun TextTable.withSizes(columnWidths: List<Int>, rowHeights: List<Int>): TextTable =
    copy(columnWidths = columnWidths, rowHeights = rowHeights).laidOut()

/** The handles of the cell in [row] and [column]: the middle of the side where it ends for its width, and that below for its height. */
fun TextTable.cellHandles(row: Int, column: Int): ItemHandles<TextTable> = CellHandles(this, row, column)

private class CellHandles(private val table: TextTable, private val row: Int, private val column: Int) : ItemHandles<TextTable> {
    private val cell = table.cell(row, column)
    private val start = cell.box.start
    private val size = (cell.box.end - start).turned(isBack = true)

    /** From the way the table is written to the way it stands on the sheet, or back. */
    private fun Point.turned(isBack: Boolean = false) = when {
        !table.isUpright -> this
        isBack -> Point(-y, x)
        else -> Point(y, -x)
    }

    override val all: List<Handle> get() = listOf(
        Handle(HandleId(WIDTH), start + Point(size.x, size.y / 2).turned()),
        Handle(HandleId(HEIGHT), start + Point(size.x / 2, size.y).turned()),
    )

    override fun moved(id: HandleId, to: Point): TextTable {
        val corner = (to - start).turned(isBack = true)
        return if (id.index == WIDTH) {
            table.withSizes(table.columnWidths.with(column, column + maxOf(cell.columnSpan, 1) - 1, corner.x), table.rowHeights)
        } else {
            table.withSizes(table.columnWidths, table.rowHeights.with(row, row + maxOf(cell.rowSpan, 1) - 1, corner.y))
        }
    }

    override fun shifted(ids: Set<HandleId>, way: Point): TextTable = ids.sorted().fold(table) { now, id ->
        val handles = now.cellHandles(row, column)
        handles.moved(id, handles.all[id.index].at + way)
    }

    /** These sizes with [last] changed so that all from [first] to it are [whole] together. */
    private fun List<Int>.with(first: Int, last: Int, whole: Int): List<Int> = toMutableList().also {
        it[last] = maxOf(LEAST_SIDE, whole - subList(first, last).sum())
    }

    private companion object {
        const val WIDTH = 0
        const val HEIGHT = 1
    }
}
