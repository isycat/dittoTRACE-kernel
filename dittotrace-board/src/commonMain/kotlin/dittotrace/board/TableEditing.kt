package dittotrace.board

import dittotrace.drawing.CellGrid
import dittotrace.drawing.CellKind
import dittotrace.drawing.Figure
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.normalized
import dittotrace.geometry.rotated
import dittotrace.model.Uuid
import kotlin.random.Random

/** This table with its columns and rows as wide and high as said. Its upper left corner stays, before its turn. */
fun BoardTable.withSizes(columnWidths: List<Int>, rowHeights: List<Int>): BoardTable {
    val first = body.cells.firstOrNull() ?: return this
    val angle = first.box.content.format.angle
    val origin = first.frame.let { it.origin.rotated(it.center, angle.normalized()) }
    val lefts = columnWidths.runningFold(0) { sum, width -> sum + width }
    val tops = rowHeights.runningFold(0) { sum, height -> sum + height }
    val cells = body.cells.mapIndexed { i, cell ->
        val row = i / columnWidths.size
        val column = i % columnWidths.size
        val lastColumn = minOf(column + maxOf(cell.columnSpan, 1), columnWidths.size)
        val lastRow = minOf(row + maxOf(cell.rowSpan, 1), rowHeights.size)
        val own = Box(lefts[column], tops[row], lefts[lastColumn], tops[lastRow])
        val box = own.moved(origin + own.center.rotated(Point.ZERO, angle) - own.center)
        val outline = Figure.Rectangle(Point(box.left, box.top), Point(box.right, box.bottom))
        if (outline == cell.box.outline) cell else cell.copy(box = cell.box.copy(outline = outline, drawn = null))
    }
    return copy(body = body.copy(columnWidths = columnWidths, rowHeights = rowHeights, cells = cells))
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
