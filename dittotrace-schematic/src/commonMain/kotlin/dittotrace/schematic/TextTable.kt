package dittotrace.schematic

import dittotrace.drawing.CellGrid
import dittotrace.drawing.CellKind
import dittotrace.drawing.Stroke
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.rotated
import dittotrace.model.Uuid

/** One cell of a table. It covers [columnSpan] columns and [rowSpan] rows, and one of 0 is covered by another cell. */
data class TableCell(
    val id: Uuid,
    val box: TextBoxContent,
    val columnSpan: Int = 1,
    val rowSpan: Int = 1,
    val isExcludedFromSimulation: Boolean = false,
    val isLocked: Boolean = false,
    val properties: Map<String, String> = emptyMap(),
)

/** A table of texts, its [cells] row by row. */
data class TextTable(
    override val id: Uuid,
    val columnWidths: List<Int>,
    val rowHeights: List<Int>,
    val cells: List<TableCell>,
    val hasBorder: Boolean = true,
    val hasHeaderLine: Boolean = true,
    val border: Stroke = Stroke(),
    val hasRowLines: Boolean = true,
    val hasColumnLines: Boolean = true,
    val separators: Stroke = Stroke(),
    override val isLocked: Boolean = false,
    override val properties: Map<String, String> = emptyMap(),
) : SchematicItem {
    val columnCount: Int get() = columnWidths.size
    val rowCount: Int get() = rowHeights.size

    fun cell(row: Int, column: Int): TableCell = cells[row * columnCount + column]

    /** Where the first cell starts, which the others are laid out from. */
    val at: Point get() = cells.firstOrNull()?.box?.start ?: Point.ZERO

    /** Whether the texts read from below. */
    val isUpright: Boolean get() = cells.firstOrNull()?.box?.content?.format?.isUpright == true

    val box: Box get() = cells.fold(Box.EMPTY) { box, cell -> box.merged(cell.box.box) }

    /** The table from [at] on with its cells side by side, turned by a quarter where [upright]. */
    fun laidOut(upright: Boolean = isUpright): TextTable {
        val at = at
        val angle = if (upright) Angle.QUARTER else Angle.ZERO
        val columns = columnWidths.runningFold(0, Int::plus)
        val rows = rowHeights.runningFold(0, Int::plus)
        return copy(
            cells = cells.mapIndexed { i, cell ->
                val row = i / columnCount
                val column = i % columnCount
                val right = columns[minOf(column + maxOf(cell.columnSpan, 1), columnCount)]
                val bottom = rows[minOf(row + maxOf(cell.rowSpan, 1), rowCount)]
                val content = cell.box.content
                cell.copy(
                    box = cell.box.copy(
                        content = content.copy(format = content.format.copy(angle = angle)),
                        start = at + Point(columns[column], rows[row]).rotated(angle),
                        end = at + Point(right, bottom).rotated(angle),
                    ),
                )
            },
        )
    }
}

/** The columns, rows and cells of this table, new ones of which get ids from [newId]. */
fun TextTable.grid(newId: () -> Uuid): CellGrid<TableCell> = CellGrid(columnWidths, rowHeights, cells, Cells(newId))

/** This table with its columns, rows and cells changed as [change] does. New cells get ids from [newId]. Null where the change gives none. */
fun TextTable.edited(newId: () -> Uuid, change: (CellGrid<TableCell>) -> CellGrid<TableCell>?): TextTable? {
    val grid = change(grid(newId)) ?: return null
    val cells = grid.cells.mapIndexed { i, cell -> if (i == 0) cell.copy(box = cell.box.copy(start = at)) else cell }
    return copy(columnWidths = grid.columnWidths, rowHeights = grid.rowHeights, cells = cells).laidOut(isUpright)
}

private class Cells(private val newId: () -> Uuid) : CellKind<TableCell> {
    override fun columnSpan(cell: TableCell): Int = cell.columnSpan

    override fun rowSpan(cell: TableCell): Int = cell.rowSpan

    override fun text(cell: TableCell): String = cell.box.content.text

    override fun blank(cell: TableCell): TableCell =
        cell.copy(id = newId(), box = cell.box.copy(content = cell.box.content.copy(text = "")))

    override fun with(cell: TableCell, columnSpan: Int, rowSpan: Int, text: String): TableCell =
        cell.copy(box = cell.box.copy(content = cell.box.content.copy(text = text)), columnSpan = columnSpan, rowSpan = rowSpan)
}
