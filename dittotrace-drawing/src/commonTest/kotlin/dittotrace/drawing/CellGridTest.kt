package dittotrace.drawing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CellGridTest {
    private data class Cell(val text: String, val across: Int = 1, val down: Int = 1)

    private object Cells : CellKind<Cell> {
        override fun columnSpan(cell: Cell) = cell.across

        override fun rowSpan(cell: Cell) = cell.down

        override fun text(cell: Cell) = cell.text

        override fun blank(cell: Cell) = cell.copy(text = "+")

        override fun with(cell: Cell, columnSpan: Int, rowSpan: Int, text: String) = Cell(text, columnSpan, rowSpan)
    }

    /** Three rows of three cells named by their places. */
    private val grid = CellGrid(listOf(10, 20, 30), listOf(1, 2, 3), "abcdefghi".map { Cell("$it") }, Cells)

    /** Its rows, with the size of cells that cover more than one place and a dot for those that are covered. */
    private fun CellGrid<Cell>.shown() = cells.chunked(columnWidths.size) { row ->
        row.joinToString(" ") { cell ->
            when {
                cell.across == 0 -> "."
                cell.across * cell.down > 1 -> "${cell.text}${cell.across}x${cell.down}"
                else -> cell.text
            }
        }
    }.map { it.replace("\n", "|") }

    private val merged = assertNotNull(grid.merged(1..2, 0..1))

    @Test
    fun rowsAndColumnsAreAddedLikeOthers() {
        val row = grid.withRow(1, like = 0)
        assertEquals(listOf("a b c", "+ + +", "d e f", "g h i") to listOf(1, 1, 2, 3), row.shown() to row.rowHeights)
        val column = grid.withColumn(3, like = 2)
        assertEquals(listOf("a b c +", "d e f +", "g h i +") to listOf(10, 20, 30, 30), column.shown() to column.columnWidths)
    }

    @Test
    fun cellsAreTakenTogetherAndApart() {
        assertEquals(listOf("a b|c|e|f2x2 .", "d . .", "g h i"), merged.shown())
        assertEquals(listOf("a b|c|e|f ", "d  ", "g h i"), merged.unmerged(0, 1).shown())
        assertNull(merged.merged(0..1, 0..0))
        assertNull(grid.merged(1..1, 1..1))
        assertNull(grid.merged(1..3, 1..1))
        assertEquals("a|b|c|e|f|d|g|h|i3x3", assertNotNull(merged.merged(0..2, 0..2)).shown()[0].substringBefore(" "))
    }

    @Test
    fun cellsTakenTogetherGrowAndShrink() {
        assertEquals(listOf("a b|c|e|f2x3 .", "+ . .", "d . .", "g h i"), merged.withRow(1, like = 0).shown())
        assertEquals(listOf("+ + +", "a b|c|e|f2x2 .", "d . .", "g h i"), merged.withRow(0, like = 0).shown())
        assertEquals(listOf("d b|c|e|f2x1 .", "g h i"), assertNotNull(merged.without(rows = setOf(0))).shown())
        assertEquals(listOf("b|c|e|f", "i"), assertNotNull(merged.without(columns = setOf(0, 1), rows = setOf(1))).shown())
        val left = assertNotNull(grid.without(columns = setOf(1)))
        assertEquals(listOf("a c", "d f", "g i") to listOf(10, 30), left.shown() to left.columnWidths)
        assertNull(grid.without(rows = setOf(0, 1, 2)))
    }

    @Test
    fun cellsPutOverOthersMakeRoom() {
        val other = CellGrid(listOf(7, 8), listOf(9), listOf(Cell("x"), Cell("y")), Cells)
        val put = assertNotNull(grid.withCells(other, 2, 2) { own, new -> own.copy(text = new.text) })
        assertEquals(listOf("a b c +", "d e f +", "g h x y"), put.shown())
        assertEquals(listOf(10, 20, 30, 8) to listOf(1, 2, 3), put.columnWidths to put.rowHeights)
        assertNull(merged.withCells(other, 1, 0) { own, _ -> own })
    }
}
