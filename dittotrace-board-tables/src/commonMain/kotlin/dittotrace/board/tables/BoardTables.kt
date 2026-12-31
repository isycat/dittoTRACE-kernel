package dittotrace.board.tables

import dittotrace.board.Board
import dittotrace.board.BoardTable
import dittotrace.board.GeneratedTable
import dittotrace.board.TableBody
import dittotrace.board.TableColumn
import dittotrace.board.rules.BoardFacts
import dittotrace.board.withSizes
import dittotrace.drawing.Figure
import dittotrace.drawing.Stroke
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Uuid
import kotlin.random.Random

/**
 * The board of these facts with all of its tables saying what is on it now, and itself where they do already. It is for after each
 * edit: tables that are right are left alone. New holes get marks, which the board keeps, so that they stay the same.
 */
fun BoardFacts.withTablesUpdated(random: Random = Random.Default): Board {
    val tables = ArrayList<Pair<Int, GeneratedTable>>()
    board.items.forEach { handle, item -> if (item is GeneratedTable) tables += handle to item }
    if (tables.isEmpty()) return board
    return TableMaker(this, random).updated(tables)
}

/**
 * The board of these facts with the table [handle] as [change] makes it, with other columns, holes, units or lines. The cells go with
 * their columns. Null where it can not be so: on a layer that is made, without columns, or with one twice.
 */
fun BoardFacts.withTableChanged(handle: Int, random: Random = Random.Default, change: (GeneratedTable) -> GeneratedTable): Board? {
    val old = board.items.find(handle) as? GeneratedTable ?: return null
    val new = change(old)
    return if (new.isPossible(old)) TableMaker(this, random).changed(handle, old, new) else null
}

/** The board of these facts with the letters of the table [handle] as high as [height], and its rows and columns as they need. */
fun BoardFacts.withTableText(handle: Int, height: Int, random: Random = Random.Default): Board? {
    val table = board.items.find(handle) as? GeneratedTable ?: return null
    val body = table.body.run { copy(rowHeights = rowHeights.map { 0 }, cells = cells.map { it.withTextHeight(height) }) }
    return TableMaker(this, random).changed(handle, table.copy(body = body), table)
}

/** The board of these facts with a table made from [source] on [layer], with its upper left corner [at] and the usual [columns]. */
fun BoardFacts.withNewTable(
    source: GeneratedTable.Source,
    layer: Layer,
    at: Point,
    columns: List<TableColumn> = usualColumns(source),
    isPlain: Boolean = false,
    random: Random = Random.Default,
): Board? {
    val line = Stroke(TABLE_LINE)
    val body = TableBody(emptyList(), emptyList(), emptyList(), border = line, separators = line)
    val notes = if (isPlain) mapOf(GeneratedTable.PLAIN to "yes") else emptyMap()
    val table = GeneratedTable(Uuid.random(random), source, columns, body, layer, properties = notes)
    return if (table.isPossible(table)) TableMaker(this, random).added(table, at) else null
}

fun usualColumns(source: GeneratedTable.Source): List<TableColumn> = source.kinds.filter { it.isUsual }.map { TableColumn(it) }

private const val TABLE_LINE = 100_000

private fun GeneratedTable.isPossible(old: GeneratedTable): Boolean {
    val isOfKind = source::class == old.source::class && columns.all { it.kind in source.kinds }
    return isOfKind && GeneratedTable.isAllowedOn(layer) && shownColumns.isNotEmpty() && columns.distinctBy { it.kind }.size == columns.size
}

private class TableMaker(private val facts: BoardFacts, random: Random) {
    private val board = facts.board
    private val holes = machinedHoles(facts)
    private val symbols = facts.drillSymbols(holes)
    private val layout = TableLayout(facts.view.texts, random)

    private fun told(table: GeneratedTable) = facts.textsFor(table, holes, symbols)

    fun updated(tables: List<Pair<Int, GeneratedTable>>): Board {
        val stale = tables.map { (handle, table) -> Triple(handle, table, told(table)) }.filterNot { (_, table, told) -> table.says(told) }
        if (stale.isEmpty()) return board
        return withMarks(stale.any { it.second.source is GeneratedTable.Holes }).edited {
            for ((handle, table, told) in stale) set(handle, layout.of(table, table, told))
        }
    }

    fun changed(handle: Int, old: GeneratedTable, new: GeneratedTable): Board =
        withMarks(new.source is GeneratedTable.Holes).edited { set(handle, layout.of(new, old, told(new))) }

    fun added(table: GeneratedTable, at: Point): Board {
        val made = layout.of(table, table, told(table))
        val start = Figure.Rectangle(at, at)
        val cells = made.body.cells.mapIndexed { i, cell -> if (i == 0) cell.copy(box = cell.box.copy(outline = start)) else cell }
        val body = made.body.run { BoardTable(made.id, copy(cells = cells), made.layer).withSizes(columnWidths, rowHeights) }.body
        return withMarks(table.source is GeneratedTable.Holes).edited { add(made.copy(body = body)) }
    }

    private fun withMarks(isAboutHoles: Boolean): Board =
        if (!isAboutHoles || symbols == board.setup.drillSymbols) board else board.copy(setup = board.setup.copy(drillSymbols = symbols))
}
