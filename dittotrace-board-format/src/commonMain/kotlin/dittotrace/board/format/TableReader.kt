package dittotrace.board.format

import dittotrace.board.BoardDrawing
import dittotrace.board.BoardTable
import dittotrace.board.BoardTableCell
import dittotrace.board.BoardTextBox
import dittotrace.board.CellPlaces
import dittotrace.board.DrillFilter
import dittotrace.board.GeneratedTable
import dittotrace.board.TableBody
import dittotrace.board.TableColumn
import dittotrace.board.TableUnit
import dittotrace.drawing.Figure
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.Margins
import dittotrace.drawing.format.Entries
import dittotrace.drawing.format.only
import dittotrace.drawing.format.values
import dittotrace.geometry.Angle
import dittotrace.model.Layer
import dittotrace.model.Uuid
import dittotrace.yaml.LineValues
import dittotrace.yaml.YamlNode

/** A table that was read, and the [values] of the line that says where it is. */
internal class ReadTable(val table: BoardDrawing, val values: LineValues)

/** Reads the [entries] of a table on [layer]. */
internal class TableReader(private val entries: Entries, private val layer: Layer) {
    private val place = entries.need("at").values(LineValues(TableForm))
    private val angle = place[TableForm.angle] ?: Angle.ZERO

    /** The table of this [kind]; null where there is no such kind. */
    fun read(kind: String): ReadTable? {
        val source = when (kind) {
            PLAIN_TABLE -> return ReadTable(BoardTable(Uuid.NIL, body(), layer), place)
            HOLE_TABLE -> holes()
            STACK_TABLE -> GeneratedTable.Stack
            else -> return null
        }
        val table = GeneratedTable(
            Uuid.NIL,
            source,
            entries.take("shows")?.list { column(it, source) }.orEmpty(),
            body(),
            layer,
            place[TableForm.unit] ?: TableUnit.MILLIMETRE,
            place[TableForm.precision] ?: GeneratedTable.DEFAULT_PRECISION,
            entries.take("rows about")?.byRow { it.text() }.orEmpty(),
        )
        return ReadTable(table, place)
    }

    private fun <T> YamlNode.byRow(read: (YamlNode) -> T): Map<Int, T> = LinkedHashMap<Int, T>().also { all ->
        entries { key, node -> all[key.toIntOrNull() ?: node.fail("'$key' is no number of a row")] = read(node) }
    }

    private fun holes(): GeneratedTable.Holes {
        val form = HolesForm
        val values = entries.values("holes", LineValues(form))
        val filter = DrillFilter(
            form.isWithoutPlated !in values,
            form.isWithoutUnplated !in values,
            form.isWithoutVias !in values,
            form.isWithoutSlots !in values,
            form.isWithoutBackDrills !in values,
            form.isWithoutCastellated !in values,
        )
        val marks = entries.take("marks")?.byRow { node -> node.only { whole().toInt() } }.orEmpty()
        return GeneratedTable.Holes(filter, form.isWithoutTotals !in values, values[form.markColumn] ?: -1, marks)
    }

    private fun column(node: YamlNode, source: GeneratedTable.Source): TableColumn {
        val column = Entries(node)
        val word = column.need("column")
        val kinds = source.kinds.associateBy { it.word.replace('_', ' ') }
        val kind = word.oneOf(kinds)
        return TableColumn(
            kind,
            column.take("heading")?.text() ?: kind.heading,
            column.take("align")?.oneOf(ALIGNS) ?: kind.align,
            column.take("width")?.only { length() } ?: 0,
            !column.flag("hidden"),
        ).also { column.finish() }
    }

    private fun lengths(key: String): List<Int> = entries.need(key).line().let { line ->
        buildList { while (!line.isAtEnd) add(line.length()) }
    }

    private fun body(): TableBody {
        val widths = lengths("columns")
        val heights = lengths("rows")
        val border = entries.values("border", LineValues(BORDER_FORM))
        val lines = entries.values("lines", LineValues(SEPARATOR_FORM))
        return TableBody(
            widths,
            heights,
            cells(widths, heights),
            BORDER_FORM.hasNoFirst !in border,
            BORDER_FORM.hasNoSecond !in border,
            BORDER_FORM.stroke.get(border),
            SEPARATOR_FORM.hasNoFirst !in lines,
            SEPARATOR_FORM.hasNoSecond !in lines,
            SEPARATOR_FORM.stroke.get(lines),
        )
    }

    private fun cells(widths: List<Int>, heights: List<Int>): List<BoardTableCell> {
        val look = entries.values("look", LineValues(BoxForm))
        val face = entries.take("font")?.text()
        val places = CellPlaces(widths, heights, checkNotNull(place[TableForm.at]), angle)
        val texts = ArrayList<String>()
        val rows = entries.take("cells") ?: return emptyList()
        rows.items { row ->
            val cells = row.texts()
            if (cells.size != widths.size) row.fail("There are ${cells.size} cells in this row, and ${widths.size} columns")
            texts += cells
        }
        if (texts.size != widths.size * heights.size) rows.fail("There should be ${heights.size} rows of cells")
        val cells = texts.mapIndexedTo(ArrayList()) { i, text ->
            BoardTableCell(look.box(TextContent(text, face, ""), places.outline(i, 1, 1), layer, angle))
        }
        entries.take("other cells")?.items { node ->
            val other = Entries(node)
            val (row, column) = other.need("cell").only { whole() to whole() }
            if (row !in 1..heights.size || column !in 1..widths.size) node.fail("There is no cell $row $column in this table")
            val index = (row.toInt() - 1) * widths.size + column.toInt() - 1
            cells[index] = cell(other, texts[index], look, face) { columns, rows -> places.outline(index, columns, rows) }
            other.finish()
        }
        return cells
    }

    private fun cell(
        other: Entries,
        text: String,
        look: LineValues,
        face: String?,
        usualOutline: (columns: Int, rows: Int) -> Figure,
    ): BoardTableCell {
        val (rows, columns) = other.take("covers")?.only { whole().toInt() to whole().toInt() } ?: (1 to 1)
        val own = other.take("look")?.values(LineValues(BoxForm)) ?: look
        val font = other.take("font")?.text()?.ifEmpty { null } ?: face
        val outline = other.boxOutline() ?: usualOutline(columns, rows)
        val box: BoardTextBox = own.box(TextContent(text, font, other.text("link")), outline, layer, angle)
        val id = own[BoxForm.id]
        val whole = box.copy(id = id ?: box.id, isLocked = BoxForm.isLocked in own, properties = other.notes())
        return BoardTableCell(whole, columns, rows)
    }

    private companion object {
        val ALIGNS = HorizontalAlign.entries.associateBy { it.name.lowercase() }
    }
}

/** This table with the id [id] and ids for its cells that follow from it. */
internal fun BoardDrawing.renewed(id: Uuid, isLocked: Boolean, notes: Map<String, String>): BoardDrawing {
    fun TableBody.identified() = copy(
        cells = cells.mapIndexed { i, cell ->
            if (cell.box.id != Uuid.NIL) cell else cell.copy(box = cell.box.copy(id = IdMixer(IdMixer.Kind.DRAWING).add(id).add(i).id()))
        },
    )
    return when (this) {
        is BoardTable -> copy(id = id, body = body.identified(), isLocked = isLocked, properties = notes)
        is GeneratedTable -> copy(id = id, body = body.identified(), isLocked = isLocked, properties = notes)
        else -> this
    }
}

internal fun LineValues.margins(): Margins {
    val (left, right) = this[BoxForm.margins] ?: return Margins(this[BoxForm.margin] ?: 0)
    return Margins(left.first, left.second, right.first, right.second)
}
