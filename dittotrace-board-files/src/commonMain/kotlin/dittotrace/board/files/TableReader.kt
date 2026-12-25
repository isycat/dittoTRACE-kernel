package dittotrace.board.files

import dittotrace.board.BoardTable
import dittotrace.board.BoardTableCell
import dittotrace.board.DrillFilter
import dittotrace.board.DrillMap
import dittotrace.board.DrillSpan
import dittotrace.board.GeneratedTable
import dittotrace.board.TableBody
import dittotrace.board.TableColumn
import dittotrace.board.TableUnit
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.LineStyle
import dittotrace.drawing.Stroke
import dittotrace.files.KicadReader
import dittotrace.files.Word
import dittotrace.files.anyText
import dittotrace.files.int
import dittotrace.files.lists
import dittotrace.files.onlyFlag
import dittotrace.files.onlyInt
import dittotrace.files.onlyLength
import dittotrace.files.onlyPoint
import dittotrace.files.stroke
import dittotrace.files.unexpected
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.syntax.Token
import dittotrace.syntax.int

/** Collects what a file says of the cells and lines of a table. */
private class TableReader(private val reader: KicadReader, private val frame: ReadFrame) {
    private var columnCount = 0
    private val columnWidths = mutableListOf<Int>()
    private val rowHeights = mutableListOf<Int>()
    private val cells = mutableListOf<BoardTableCell>()
    private var plain = TableBody(emptyList(), emptyList(), emptyList())

    /** Reads the list that begins with [word] if it is about these; false for any other. */
    fun read(word: Word): Boolean {
        when (word) {
            Word.COLUMN_COUNT -> columnCount = reader.onlyInt()
            Word.COLUMN_WIDTHS -> lengths(columnWidths)
            Word.ROW_HEIGHTS -> lengths(rowHeights)
            Word.CELLS -> reader.lists {
                if (it != Word.TABLE_CELL) reader.unexpected()
                var columns = 1
                var rows = 1
                val box = reader.textBox(frame) { ofColumns, ofRows ->
                    columns = ofColumns
                    rows = ofRows
                }
                cells += BoardTableCell(box, columns, rows)
            }
            Word.BORDER -> reader.lists {
                plain = when (it) {
                    Word.EXTERNAL -> plain.copy(hasBorder = reader.onlyFlag())
                    Word.HEADER -> plain.copy(hasHeaderLine = reader.onlyFlag())
                    Word.STROKE -> plain.copy(border = reader.stroke(NO_STROKE))
                    else -> reader.unexpected()
                }
            }
            Word.SEPARATORS -> reader.lists {
                plain = when (it) {
                    Word.ROWS -> plain.copy(hasRowLines = reader.onlyFlag())
                    Word.COLS -> plain.copy(hasColumnLines = reader.onlyFlag())
                    Word.STROKE -> plain.copy(separators = reader.stroke(NO_STROKE))
                    else -> reader.unexpected()
                }
            }
            else -> return false
        }
        return true
    }

    private fun lengths(target: MutableList<Int>) {
        target.clear()
        while (reader.next() != Token.CLOSE) target += reader.currentLength()
    }

    fun body(): TableBody {
        val columns = maxOf(1, columnCount)
        if (cells.size % columns != 0) reader.fail("a row of a table has too few cells")
        val rows = cells.size / columns
        return plain.copy(
            columnWidths = List(columns) { columnWidths.getOrElse(it) { 0 } },
            rowHeights = List(rows) { rowHeights.getOrElse(it) { 0 } },
            cells = cells,
        )
    }

    private companion object {
        val NO_STROKE = Stroke(-1, LineStyle.SOLID)
    }
}

internal fun KicadReader.table(frame: ReadFrame): BoardTable {
    val head = ItemHead(this)
    val body = TableReader(this, frame)
    var layer = Layer.FRONT_SILK
    lists {
        when {
            it == Word.LAYER -> layer = onlyLayer(frame)
            // Angles of tables were written once and never read.
            it == Word.ANGLE -> skip()
            head.read(it) || body.read(it) -> {}
            else -> unexpected()
        }
    }
    return BoardTable(head.id, body.body(), layer, head.isLocked, head.properties)
}

private val UNITS = TABLE_UNITS.entries.associate { it.value to it.key }

private val ALIGNS = HorizontalAlign.entries.associateBy { it.name.lowercase() }

/** Reads a table of [source], a list that newer files can say more in than is known here. */
internal fun KicadReader.generatedTable(plain: GeneratedTable.Source, frame: ReadFrame): GeneratedTable {
    val head = ItemHead(this)
    val body = TableReader(this, frame)
    var source = plain
    var layer = Layer.FRONT_SILK
    var unit = TableUnit.MILLIMETRE
    var precision = GeneratedTable.DEFAULT_PRECISION
    val columns = mutableListOf<TableColumn>()
    val rowKeys = mutableMapOf<Int, String>()
    openLists { word ->
        when (word) {
            null -> skip()
            Word.LAYER -> layer = onlyLayer(frame)
            Word.UNITS -> {
                unit = UNITS[anyText()] ?: unit
                close()
            }
            Word.PRECISION -> precision = onlyInt()
            Word.COLUMN -> columns += column(source)
            Word.ROW_KEYS -> lists {
                if (it != Word.KEY) unexpected()
                rowKeys[int()] = anyText()
                close()
            }
            else -> {
                val holes = source as? GeneratedTable.Holes
                val changed = holes?.let { changedHoles(word, it) }
                if (changed != null) {
                    source = changed
                } else if (!head.read(word) && !body.read(word)) {
                    skip()
                }
            }
        }
    }
    val shown = columns.ifEmpty { source.kinds.filter { it.isUsual }.map { TableColumn(it) } }
    if (shown.none { it.isShown } || shown.distinctBy { it.kind }.size != shown.size) fail("a table with these columns cannot be")
    if (!GeneratedTable.isAllowedOn(layer)) fail("a table made from the board is on a layer for notes")
    return GeneratedTable(
        head.id,
        source,
        shown,
        body.body(),
        layer,
        unit,
        precision,
        rowKeys,
        head.isLocked,
        head.properties,
    )
}

/** Reads the lists up to the end of the one the reader is in. [read] is given null for a list with an unknown word. */
internal inline fun KicadReader.openLists(read: (Word?) -> Unit) {
    while (next() != Token.CLOSE) {
        if (token != Token.OPEN) fail("a list is needed here")
        next()
        read(word)
    }
}

private fun KicadReader.column(source: GeneratedTable.Source): TableColumn {
    var column: TableColumn? = null
    var heading: String? = null
    var align: HorizontalAlign? = null
    var width = 0
    var isShown = true
    openLists { word ->
        when (word) {
            Word.ID -> {
                val name = anyText()
                column = source.kinds.find { it.word == name }?.let { TableColumn(it) }
                close()
            }
            Word.NAME -> {
                heading = anyText()
                close()
            }
            Word.JUSTIFY -> {
                align = ALIGNS[anyText()]
                close()
            }
            Word.WIDTH -> width = onlyLength()
            Word.HIDE -> isShown = !onlyFlag()
            else -> skip()
        }
    }
    val known = column ?: fail("an unknown column")
    return known.copy(heading = heading ?: known.heading, align = align ?: known.align, width = width, isShown = isShown)
}

/** Reads a list that only a table of holes has; null where [word] is of another. */
private fun KicadReader.changedHoles(word: Word, source: GeneratedTable.Holes): GeneratedTable.Holes? = when (word) {
    Word.TOTALS -> source.copy(hasTotals = onlyFlag())
    Word.FILTER -> {
        var filter = DrillFilter()
        lists {
            filter = when (it) {
                Word.PLATED -> filter.copy(plated = onlyFlag())
                Word.NPTH -> filter.copy(unplated = onlyFlag())
                Word.VIAS -> filter.copy(vias = onlyFlag())
                Word.SLOTS -> filter.copy(slots = onlyFlag())
                Word.BACKDRILL -> filter.copy(backDrills = onlyFlag())
                Word.CASTELLATED -> filter.copy(castellated = onlyFlag())
                else -> unexpected()
            }
        }
        source.copy(filter = filter)
    }
    Word.ROW_SHAPES -> {
        var column = source.markColumn
        val marks = source.marks.toMutableMap()
        lists {
            when (it) {
                Word.COLUMN -> column = onlyInt()
                Word.SHAPE -> marks[int()] = onlyInt()
                else -> unexpected()
            }
        }
        source.copy(markColumn = column, marks = marks)
    }
    else -> null
}

internal fun KicadReader.drillMap(frame: ReadFrame): DrillMap {
    val head = ItemHead(this)
    var map = DrillMap(head.id, Layer.DRAWINGS, Point.ZERO)
    openLists { word ->
        when (word) {
            null -> skip()
            Word.LAYER -> map = map.copy(layer = onlyLayer(frame))
            Word.OFFSET -> map = map.copy(offset = onlyPoint())
            Word.SIZE -> map = map.copy(markSize = onlyLength())
            Word.SPAN -> map = map.copy(span = drillSpan())
            Word.OUTLINE_SLOTS -> map = map.copy(outlinesSlots = onlyFlag())
            Word.GUIDE_CROSS -> map = map.copy(hasGuideCross = onlyFlag())
            else -> if (!head.read(word)) skip()
        }
    }
    if (!GeneratedTable.isAllowedOn(map.layer)) fail("a drill map is on a layer for notes")
    return map.copy(id = head.id, isLocked = head.isLocked, properties = head.properties)
}

private fun KicadReader.drillSpan(): DrillSpan? {
    next()
    if (word == Word.ALL) {
        close()
        return null
    }
    var span = DrillSpan(Layer.ofFileName(currentText()), Layer.ofFileName(anyText()))
    while (next() != Token.CLOSE) {
        when (word) {
            Word.BACKDRILL -> span = span.copy(isBackDrill = true)
            Word.NPTH -> span = span.copy(isUnplated = true)
            else -> {}
        }
    }
    return span
}
