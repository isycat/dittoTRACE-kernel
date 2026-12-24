package dittotrace.schematic

import dittotrace.drawing.Stroke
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
}
