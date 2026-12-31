package dittotrace.board

import dittotrace.drawing.CellGrid
import dittotrace.drawing.CellKind
import dittotrace.drawing.Figure
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.normalized
import dittotrace.geometry.rotated
import dittotrace.model.Uuid
import kotlin.random.Random

/** This table with its columns and rows as wide and high as said. Its upper left corner stays, before its turn. */
fun BoardTable.withSizes(columnWidths: List<Int>, rowHeights: List<Int>): BoardTable {
    val places = CellPlaces(columnWidths, rowHeights, body.origin ?: return this, body.cells.first().box.content.format.angle)
    val cells = body.cells.mapIndexed { i, cell ->
        val outline = places.outline(i, cell.columnSpan, cell.rowSpan)
        if (outline == cell.box.outline) cell else cell.copy(box = cell.box.copy(outline = outline, drawn = null))
    }
    return copy(body = body.copy(columnWidths = columnWidths, rowHeights = rowHeights, cells = cells))
}

/** Where the upper left corner of the table is before it is turned; null where it has no cells. */
val TableBody.origin: Point? get() = cells.firstOrNull()?.let { first ->
    first.frame.let { it.origin.rotated(it.center, first.box.content.format.angle.normalized()) }
}

/** Where the cells are of a table with these columns and rows, whose corner is at [origin] and which is turned by [angle]. */
class CellPlaces(
    private val columnWidths: List<Int>,
    private val rowHeights: List<Int>,
    private val origin: Point,
    private val angle: Angle,
) {
    private val lefts = columnWidths.runningFold(0) { sum, width -> sum + width }
    private val tops = rowHeights.runningFold(0) { sum, height -> sum + height }

    /** The outline of the cell [index], counted row by row, that covers so many columns and rows. */
    fun outline(index: Int, columnSpan: Int, rowSpan: Int): Figure.Rectangle {
        val row = index / columnWidths.size
        val column = index % columnWidths.size
        val lastColumn = minOf(column + maxOf(columnSpan, 1), columnWidths.size)
        val lastRow = minOf(row + maxOf(rowSpan, 1), rowHeights.size)
        val own = Box(lefts[column], tops[row], lefts[lastColumn], tops[lastRow])
        val box = own.moved(origin + own.center.rotated(Point.ZERO, angle) - own.center)
        return Figure.Rectangle(Point(box.left, box.top), Point(box.right, box.bottom))
    }
}

private val BoardTableCell.frame: Box get() = (box.outline as? Figure.Rectangle)?.box ?: Box(0, 0, 0, 0)

/** This table with its columns, rows and cells changed as [change] does. New cells get ids from [random]. Null where the change gives none. */
fun BoardTable.edited(random: Random = Random.Default, change: (CellGrid<BoardTableCell>) -> CellGrid<BoardTableCell>?): BoardTable? {
    val grid = change(CellGrid(body.columnWidths, body.rowHeights, body.cells, Cells(random))) ?: return null
    val place = body.cells.firstOrNull()?.box?.outline ?: return null
    val cells = grid.cells.mapIndexed { i, cell -> if (i == 0) cell.copy(box = cell.box.copy(outline = place)) else cell }
    return copy(body = body.copy(columnWidths = grid.columnWidths, rowHeights = grid.rowHeights, cells = cells))
        .withSizes(grid.columnWidths, grid.rowHeights)
}

private class Cells(private val random: Random) : CellKind<BoardTableCell> {
    override fun columnSpan(cell: BoardTableCell): Int = cell.columnSpan

    override fun rowSpan(cell: BoardTableCell): Int = cell.rowSpan

    override fun text(cell: BoardTableCell): String = cell.box.content.text

    override fun blank(cell: BoardTableCell): BoardTableCell =
        cell.copy(box = cell.box.copy(id = Uuid.random(random), content = cell.box.content.copy(text = ""), drawn = null))

    override fun with(cell: BoardTableCell, columnSpan: Int, rowSpan: Int, text: String): BoardTableCell = cell.copy(
        box = if (text == text(cell)) cell.box else cell.box.copy(content = cell.box.content.copy(text = text), drawn = null),
        columnSpan = columnSpan,
        rowSpan = rowSpan,
    )
}
