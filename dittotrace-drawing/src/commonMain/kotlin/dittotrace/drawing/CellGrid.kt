package dittotrace.drawing

/** What a [CellGrid] needs to know of the cells of a table. */
interface CellKind<C> {
    /** How many columns and rows a cell covers, 0 for one that another covers. */
    fun columnSpan(cell: C): Int

    fun rowSpan(cell: C): Int

    fun text(cell: C): String

    /** A cell for a new place that looks like [cell] and says nothing. */
    fun blank(cell: C): C

    fun with(cell: C, columnSpan: Int = columnSpan(cell), rowSpan: Int = rowSpan(cell), text: String = text(cell)): C
}

/** The columns and rows of a table and its [cells] row by row, to which columns and rows are added and from which they are taken. */
class CellGrid<C>(val columnWidths: List<Int>, val rowHeights: List<Int>, val cells: List<C>, private val kind: CellKind<C>) {
    /** The columns and rows that a cell covers, more than one. */
    private data class Block(val columns: IntRange, val rows: IntRange)

    private fun cell(row: Int, column: Int): C = cells[row * columnWidths.size + column]

    private fun blocks(): List<Block> = cells.mapIndexedNotNull { i, cell ->
        val column = i % columnWidths.size
        val row = i / columnWidths.size
        val across = kind.columnSpan(cell)
        val down = kind.rowSpan(cell)
        if (across < 1 || down < 1 || across * down == 1) {
            null
        } else {
            Block(column..<minOf(column + across, columnWidths.size), row..<minOf(row + down, rowHeights.size))
        }
    }

    /** The grid with these columns, rows and cells, and with [blocks] of cells taken together, whatever was taken together in it. */
    private fun with(widths: List<Int>, heights: List<Int>, cells: List<C>, blocks: List<Block>): CellGrid<C> {
        val new = cells.toMutableList()
        for ((columns, rows) in blocks) {
            for (row in rows) {
                for (column in columns) {
                    val i = row * widths.size + column
                    val isFirst = row == rows.first && column == columns.first
                    new[i] = if (isFirst) kind.with(new[i], columns.count(), rows.count()) else kind.with(new[i], 0, 0)
                }
            }
        }
        return CellGrid(widths, heights, new, kind)
    }

    /** Where [range] is after a place is made at [at]. It grows where that is within it. */
    private fun IntRange.madeRoomAt(at: Int) = (if (first >= at) first + 1 else first)..(if (last >= at) last + 1 else last)

    /** This with a row at [at] that looks as the row [like] does. */
    fun withRow(at: Int, like: Int): CellGrid<C> {
        val row = columnWidths.indices.map { kind.with(kind.blank(cell(like, it)), 1, 1) }
        val cut = at * columnWidths.size
        return with(
            columnWidths,
            rowHeights.take(at) + rowHeights[like] + rowHeights.drop(at),
            cells.take(cut) + row + cells.drop(cut),
            blocks().map { it.copy(rows = it.rows.madeRoomAt(at)) },
        )
    }

    /** This with a column at [at] that looks as the column [like] does. */
    fun withColumn(at: Int, like: Int): CellGrid<C> = with(
        columnWidths.take(at) + columnWidths[like] + columnWidths.drop(at),
        rowHeights,
        cells.chunked(columnWidths.size).flatMap { row -> row.take(at) + kind.with(kind.blank(row[like]), 1, 1) + row.drop(at) },
        blocks().map { it.copy(columns = it.columns.madeRoomAt(at)) },
    )

    /** This without [columns] and [rows], null where nothing is left. What is left of cells taken together stays so, with its text. */
    fun without(columns: Set<Int> = emptySet(), rows: Set<Int> = emptySet()): CellGrid<C>? {
        val leftColumns = columnWidths.indices - columns
        val leftRows = rowHeights.indices - rows
        if (leftColumns.isEmpty() || leftRows.isEmpty()) return null
        if (leftColumns.size == columnWidths.size && leftRows.size == rowHeights.size) return this
        val blocks = blocks()
        val now = cells.toMutableList()
        val left = blocks.mapNotNull { block ->
            val across = leftColumns.indices.filter { leftColumns[it] in block.columns }
            val down = leftRows.indices.filter { leftRows[it] in block.rows }
            if (across.isEmpty() || down.isEmpty()) return@mapNotNull null
            val from = cell(block.rows.first, block.columns.first)
            now[leftRows[down[0]] * columnWidths.size + leftColumns[across[0]]].let { first ->
                if (first !== from) {
                    now[leftRows[down[0]] * columnWidths.size + leftColumns[across[0]]] = kind.with(first, 1, 1, kind.text(from))
                }
            }
            Block(across.first()..across.last(), down.first()..down.last())
        }
        return with(
            leftColumns.map(columnWidths::get),
            leftRows.map(rowHeights::get),
            leftRows.flatMap { row -> leftColumns.map { now[row * columnWidths.size + it] } },
            left,
        )
    }

    /** This with the cells in [columns] and [rows] taken together, one text below the other. Null where they cut others that are. */
    fun merged(columns: IntRange, rows: IntRange): CellGrid<C>? {
        if (columns.first !in columnWidths.indices || columns.last !in columnWidths.indices) return null
        if (rows.first !in rowHeights.indices || rows.last !in rowHeights.indices || columns.count() * rows.count() < 2) return null
        fun IntRange.holds(other: IntRange) = other.first in this && other.last in this
        fun IntRange.meets(other: IntRange) = first <= other.last && other.first <= last
        val (met, others) = blocks().partition { it.columns.meets(columns) && it.rows.meets(rows) }
        if (met.any { !columns.holds(it.columns) || !rows.holds(it.rows) }) return null
        val text = rows.flatMap { row -> columns.map { kind.text(cell(row, it)) } }.filter { it.isNotEmpty() }.joinToString("\n")
        val new = cells.mapIndexed { i, cell ->
            val column = i % columnWidths.size
            val row = i / columnWidths.size
            when {
                column !in columns || row !in rows -> cell
                column == columns.first && row == rows.first -> kind.with(cell, text = text)
                else -> kind.with(cell, text = "")
            }
        }
        return with(columnWidths, rowHeights, new, others + Block(columns, rows))
    }

    /** This with the cell in [row] and [column] covering only its own place. */
    fun unmerged(row: Int, column: Int): CellGrid<C> {
        val block = blocks().find { it.columns.first == column && it.rows.first == row } ?: return this
        val new = cells.mapIndexed { i, cell ->
            if (i % columnWidths.size in block.columns && i / columnWidths.size in block.rows) kind.with(cell, 1, 1) else cell
        }
        return CellGrid(columnWidths, rowHeights, new, kind)
    }

    /**
     * This with the cells of [other] put over its own from [row] and [column] on, each [put] into the one that is there. Columns and rows
     * are added at the end where they are needed, as those of [other]. Null where some of the cells are taken together.
     */
    fun <D> withCells(other: CellGrid<D>, row: Int, column: Int, put: (own: C, new: D) -> C): CellGrid<C>? {
        val columns = column..<column + other.columnWidths.size
        val rows = row..<row + other.rowHeights.size
        var grid = this
        while (grid.columnWidths.size <= columns.last) grid = grid.withColumn(grid.columnWidths.size, grid.columnWidths.lastIndex)
        while (grid.rowHeights.size <= rows.last) grid = grid.withRow(grid.rowHeights.size, grid.rowHeights.lastIndex)
        fun isCovered(block: Block) = block.columns.any { it in columns } && block.rows.any { it in rows }
        if (grid.blocks().any(::isCovered) || other.blocks().isNotEmpty()) return null
        val width = grid.columnWidths.size
        val new = grid.cells.mapIndexed { i, cell ->
            if (i % width in columns && i / width in rows) put(cell, other.cell(i / width - row, i % width - column)) else cell
        }
        return CellGrid(
            grid.columnWidths.mapIndexed { i, own -> if (i < columnWidths.size) own else other.columnWidths[i - column] },
            grid.rowHeights.mapIndexed { i, own -> if (i < rowHeights.size) own else other.rowHeights[i - row] },
            new,
            kind,
        )
    }
}
