package dittotrace.schematic.editing

import dittotrace.drawing.CellGrid
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.schematic.Schematic
import dittotrace.schematic.TableCell
import dittotrace.schematic.TextTable
import dittotrace.schematic.edited
import dittotrace.schematic.grid

/** What is done to the columns, rows and cells of a table. */
sealed interface TableChange {
    val name: String

    /** Puts an empty row at [at] that looks as the row [like] does. */
    data class AddRow(val at: Int, val like: Int) : TableChange {
        override val name get() = "Add Row"
    }

    /** Puts an empty column at [at] that looks as the column [like] does. */
    data class AddColumn(val at: Int, val like: Int) : TableChange {
        override val name get() = "Add Column"
    }

    /** Takes columns and rows out, and the table with the last of them. */
    data class Remove(val columns: Set<Int> = emptySet(), val rows: Set<Int> = emptySet()) : TableChange {
        override val name get() = if (columns.isEmpty()) "Delete Rows" else "Delete Columns"
    }

    /** Has the first of some cells cover the others and say what all of them did. */
    data class Merge(val columns: IntRange, val rows: IntRange) : TableChange {
        override val name get() = "Merge Cells"
    }

    /** Has a cell cover its own place only. */
    data class Unmerge(val row: Int, val column: Int) : TableChange {
        override val name get() = "Unmerge Cells"
    }

    /** Puts the texts of [table] and how they look into the cells from [row] and [column] on. Columns and rows are added as needed. */
    data class Paste(val table: TextTable, val row: Int, val column: Int) : TableChange {
        override val name get() = "Paste Cells"
    }
}

/** Changes the columns, rows and cells of a table. */
data class ChangeTable(override val path: String, val item: Int, val change: TableChange, override val seed: Uuid) : SheetCommand {
    override val name get() = change.name

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        draft.refusal(listOf(item))?.let { return it }
        val table = draft[item] as? TextTable ?: return Outcome.Refused("The item is not a table", listOf(item))
        if (!change.fits(table)) return Outcome.Refused("The table has no such column or row", listOf(item))
        val new = table.edited(draft::newId) { it.with(change) }
        when {
            new != null -> draft[item] = new
            change is TableChange.Remove -> draft.remove(item)
            else -> return Outcome.Refused("The cells are part of others that are merged", listOf(item))
        }
        return null
    }

    private fun TableChange.fits(table: TextTable): Boolean {
        val columns = 0..<table.columnCount
        val rows = 0..<table.rowCount
        return when (this) {
            is TableChange.AddRow -> at in 0..table.rowCount && like in rows
            is TableChange.AddColumn -> at in 0..table.columnCount && like in columns
            is TableChange.Remove -> this.columns.all { it in columns } && this.rows.all { it in rows }
            is TableChange.Merge -> this.columns.all { it in columns } && this.rows.all { it in rows }
            is TableChange.Unmerge -> row in rows && column in columns
            is TableChange.Paste -> row in rows && column in columns
        }
    }

    private fun CellGrid<TableCell>.with(change: TableChange): CellGrid<TableCell>? = when (change) {
        is TableChange.AddRow -> withRow(change.at, change.like)
        is TableChange.AddColumn -> withColumn(change.at, change.like)
        is TableChange.Remove -> without(change.columns, change.rows)
        is TableChange.Merge -> merged(change.columns, change.rows)
        is TableChange.Unmerge -> unmerged(change.row, change.column)
        is TableChange.Paste -> withCells(change.table.grid { Uuid.NIL }, change.row, change.column, ::put)
    }

    private fun put(own: TableCell, new: TableCell) = own.copy(
        box = own.box.copy(
            content = new.box.content.copy(format = new.box.content.format.copy(angle = own.box.content.format.angle)),
            stroke = new.box.stroke,
            fill = new.box.fill,
        ),
    )
}
