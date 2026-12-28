package dittotrace.board.format

import dittotrace.board.BoardItem
import dittotrace.board.BoardTable
import dittotrace.board.BoardTableCell
import dittotrace.board.CellPlaces
import dittotrace.board.DrillFilter
import dittotrace.board.GeneratedTable
import dittotrace.board.TableBody
import dittotrace.board.TableColumn
import dittotrace.board.TableUnit
import dittotrace.board.origin
import dittotrace.drawing.Figure
import dittotrace.drawing.LineStyle
import dittotrace.drawing.format.TableLinesForm
import dittotrace.drawing.format.notes
import dittotrace.drawing.format.written
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Uuid
import dittotrace.yaml.LineSlot
import dittotrace.yaml.LineValues
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.cleaned
import dittotrace.yaml.flag
import dittotrace.yaml.write

/** Writes tables: the texts row by row, how most cells look, and only of the others how they do. */
internal class TableWriter(private val named: Set<Uuid>) {
    fun write(writer: YamlWriter, item: BoardTable) = with(writer) {
        text("table", PLAIN_TABLE)
        line("at") { write(placeOf(item, item.body)) }
        body(item.body, item.layer)
        notes(item.properties)
    }

    fun write(writer: YamlWriter, item: GeneratedTable) = with(writer) {
        val source = item.source
        text("table", if (source is GeneratedTable.Holes) HOLE_TABLE else STACK_TABLE)
        val values = placeOf(item, item.body)
        values.say(TableForm.unit, item.unit, TableUnit.MILLIMETRE)
        values.say(TableForm.precision, item.precision, GeneratedTable.DEFAULT_PRECISION)
        line("at") { write(values) }
        if (source is GeneratedTable.Holes) holes(source)
        list("shows", item.columns) { column -> item { column(column) } }
        section("rows about") { for (row in item.rowKeys.keys.sorted()) text(row.toString(), item.rowKeys.getValue(row)) }
        body(item.body, item.layer)
        notes(item.properties)
    }

    private fun placeOf(item: BoardItem, body: TableBody): LineValues {
        val values = valuesOf(item, TableForm, named)
        values[TableForm.at] = body.origin ?: Point.ZERO
        values.say(TableForm.angle, body.angle, Angle.ZERO)
        return values
    }

    private fun YamlWriter.holes(source: GeneratedTable.Holes) {
        val form = HolesForm
        val values = LineValues(form)
        for ((slot, isShown) in HOLE_KINDS) values.say(slot, !isShown(source.filter))
        values.say(form.isWithoutTotals, !source.hasTotals)
        if (source.markColumn >= 0) values[form.markColumn] = source.markColumn
        written("holes", values)
        section("marks") {
            for (row in source.marks.keys.sorted()) line(row.toString()) { whole(source.marks.getValue(row).toLong()) }
        }
    }

    private fun YamlWriter.column(column: TableColumn) {
        text("column", column.kind.word.replace('_', ' '))
        if (column.heading != column.kind.heading) text("heading", column.heading)
        if (column.align != column.kind.align) text("align", column.align.name.lowercase())
        if (column.width > 0) line("width") { length(column.width) }
        if (!column.isShown) flag("hidden", true)
    }

    private fun YamlWriter.body(body: TableBody, layer: Layer) {
        line("columns") { body.columnWidths.forEach { length(it) } }
        line("rows") { body.rowHeights.forEach { length(it) } }
        val border = LineValues(BORDER_FORM)
        border.say(BORDER_FORM.hasNoFirst, !body.hasBorder)
        border.say(BORDER_FORM.hasNoSecond, !body.hasHeaderLine)
        BORDER_FORM.stroke.set(border, body.border)
        written("border", border)
        val lines = LineValues(SEPARATOR_FORM)
        lines.say(SEPARATOR_FORM.hasNoFirst, !body.hasRowLines)
        lines.say(SEPARATOR_FORM.hasNoSecond, !body.hasColumnLines)
        SEPARATOR_FORM.stroke.set(lines, body.separators)
        written("lines", lines)
        cells(body, layer)
    }

    /** The angle of the first cell, by which the table is turned. */
    private val TableBody.angle: Angle get() = cells.firstOrNull()?.box?.content?.format?.angle?.cleaned() ?: Angle.ZERO

    /** How a cell looks, but for what is only its own. */
    private class Look(val face: String?, val values: LineValues) {
        val said = values.said() + face
    }

    /** The look of a [cell], whose angle is that by which it is turned beyond its table. */
    private fun lookOf(cell: BoardTableCell, angle: Angle, layer: Layer): Look {
        val content = cell.box.content
        val format = content.format
        val inTable = cell.box.copy(content = content.copy(format = format.copy(angle = (format.angle.cleaned() - angle).cleaned())))
        return Look(format.face, LineValues(BoxForm).also { it.set(inTable, layer, named) })
    }

    private fun YamlWriter.cells(body: TableBody, layer: Layer) {
        val angle = body.angle
        val looks = body.cells.map { lookOf(it, angle, layer) }
        val said = looks.groupingBy { it.said }.eachCount().maxByOrNull { it.value }?.key ?: return
        val usual = looks.first { it.said == said }
        written("look", usual.values)
        usual.face?.let { text("font", it) }
        list("cells", body.cells.chunked(body.columnCount)) { row -> textsItem(row.map { it.box.content.text }) }
        val places = CellPlaces(body.columnWidths, body.rowHeights, checkNotNull(body.origin), angle)
        section("other cells") {
            body.cells.forEachIndexed { i, cell ->
                val look = looks[i].takeIf { it.said != said }
                val outline = cell.box.outline.takeIf { it != places.outline(i, cell.columnSpan, cell.rowSpan) }
                if (look != null || outline != null || !cell.isPlain) {
                    item {
                        cell(cell, i / body.columnCount, i % body.columnCount)
                        if (outline != null) boxOutline(outline)
                        if (look != null) written("look", look.values)
                        if (look != null && look.face != usual.face) text("font", look.face.orEmpty())
                        if (cell.box.content.link.isNotEmpty()) text("link", cell.box.content.link)
                        notes(cell.box.properties)
                    }
                }
            }
        }
    }

    private val BoardTableCell.isPlain: Boolean
        get() = columnSpan == 1 && rowSpan == 1 && box.content.link.isEmpty() && box.properties.isEmpty()

    private fun YamlWriter.cell(cell: BoardTableCell, row: Int, column: Int) {
        line("cell") { whole(row + 1L).whole(column + 1L) }
        if (cell.columnSpan != 1 || cell.rowSpan != 1) line("covers") { whole(cell.rowSpan.toLong()).whole(cell.columnSpan.toLong()) }
    }
}

internal const val PLAIN_TABLE = "texts"
internal const val HOLE_TABLE = "holes"
internal const val STACK_TABLE = "stack"

internal val BORDER_FORM = TableLinesForm.border(LineStyle.SOLID)
internal val SEPARATOR_FORM = TableLinesForm.separators(LineStyle.SOLID)

/** The kinds of holes that a table can leave out. */
private val HOLE_KINDS = listOf<Pair<LineSlot<Unit>, (DrillFilter) -> Boolean>>(
    HolesForm.isWithoutPlated to { it.plated },
    HolesForm.isWithoutUnplated to { it.unplated },
    HolesForm.isWithoutVias to { it.vias },
    HolesForm.isWithoutSlots to { it.slots },
    HolesForm.isWithoutBackDrills to { it.backDrills },
    HolesForm.isWithoutCastellated to { it.castellated },
)
