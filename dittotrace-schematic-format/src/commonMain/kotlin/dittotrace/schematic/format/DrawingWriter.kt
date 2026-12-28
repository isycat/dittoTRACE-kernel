package dittotrace.schematic.format

import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.StyledText
import dittotrace.drawing.format.FigureKind
import dittotrace.drawing.format.FileOrder
import dittotrace.drawing.format.FileShelf
import dittotrace.drawing.format.LINE
import dittotrace.drawing.format.OUTLINE
import dittotrace.drawing.format.face
import dittotrace.drawing.format.lineItem
import dittotrace.drawing.format.notes
import dittotrace.drawing.format.outline
import dittotrace.drawing.format.written
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.schematic.Drawing
import dittotrace.schematic.Line
import dittotrace.schematic.Note
import dittotrace.schematic.Picture
import dittotrace.schematic.RuleArea
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.TableCell
import dittotrace.schematic.TextBox
import dittotrace.schematic.TextBoxContent
import dittotrace.schematic.TextTable
import dittotrace.yaml.LineValues
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.cleaned
import dittotrace.yaml.write

/** Writes what is only drawn on a sheet. The ids of what is [named] elsewhere are written with it. */
internal class DrawingWriter(private val named: Set<Uuid>, private val files: FileShelf) {
    fun write(writer: YamlWriter, items: List<SchematicItem>) {
        val drawings = items.mapNotNull { item -> placeOf(item)?.let { item to it } }
        val order = FileOrder<Pair<SchematicItem, SchematicPlace>>(compareBy { it.second }) { (item, _) ->
            YamlWriter(PLACES).also { with(DrawingWriter(emptySet(), files)) { it.drawing(item) } }.toByteArray()
        }
        writer.list("drawings", order.sorted(drawings)) { drawing(it.first) }
    }

    private fun placeOf(item: SchematicItem): SchematicPlace? = when (item) {
        is Line -> if (item.kind == Line.Kind.NOTE) SchematicPlace(0, minOf(item.start, item.end)) else null
        is Drawing -> SchematicPlace(0, item.graphic.figure.anchor)
        is Note -> SchematicPlace(1, item.at)
        is TextBox -> SchematicPlace(1, item.box.start)
        is TextTable -> SchematicPlace(2, item.at)
        is Picture -> SchematicPlace(2, item.at)
        else -> null
    }

    private fun YamlWriter.drawing(item: SchematicItem) {
        when (item) {
            is Line -> shape(
                item,
                Graphic(Figure.Segment(item.start, item.end), item.stroke, startEnding = item.startEnding, endEnding = item.endEnding),
            )
            is Drawing -> shape(item, item.graphic)
            is Note -> item { note(item) }
            is TextBox -> item { box(item) }
            is TextTable -> item { table(item) }
            is Picture -> item { picture(item) }
            else -> error("no drawing: $item")
        }
    }

    private fun shapeValues(item: SchematicItem, graphic: Graphic): LineValues {
        val form = ShapeForm.ALL.getValue(FigureKind.of(graphic.figure))
        val values = valuesOf(item, form, named)
        form.figure.set(values, graphic.figure)
        form.graphic.set(values, graphic)
        return values
    }

    private fun YamlWriter.shape(item: SchematicItem, graphic: Graphic) {
        val outline = (graphic.figure as? Figure.Polygon)?.line
        lineItem(outline != null || item.properties.isNotEmpty(), { write(shapeValues(item, graphic)) }) {
            if (outline != null) outline(OUTLINE, outline)
            notes(item.properties)
        }
    }

    /** Writes the areas whose symbols and nets take over what those say; [showings] tells how they differ from place to place. */
    fun areas(writer: YamlWriter, areas: List<RuleArea>, showings: (RuleArea) -> List<Showing>) {
        fun YamlWriter.area(area: RuleArea) {
            line(LINE) { write(shapeValues(area, area.graphic)) }
            outline(OUTLINE, area.outline.line)
            attributes(area.attributes)
            showings("", showings(area), area.attributes)
            notes(area.properties)
        }
        val order = FileOrder<RuleArea>(compareBy { it.outline.anchor }) { area ->
            YamlWriter(PLACES).also { it.item { area(area.copy(id = Uuid.NIL)) } }.toByteArray()
        }
        writer.list("rule areas", order.sorted(areas)) { item { area(it) } }
    }

    private fun YamlWriter.note(item: Note) {
        text("text", item.content.text)
        val values = valuesOf(item, NoteForm, named)
        values[NoteForm.at] = item.at
        NoteForm.look.set(values, item.content.format)
        values.say(NoteForm.isNotSimulated, item.isExcludedFromSimulation)
        line("at") { write(values) }
        face(item.content)
        notes(item.properties)
    }

    private fun YamlWriter.box(item: TextBox) {
        text("text box", item.box.content.text)
        corners(item.box)
        val values = valuesOf(item, BoxForm, named)
        values.set(item.box, item.isExcludedFromSimulation)
        written("look", values)
        face(item.box.content)
        notes(item.properties)
    }

    private fun YamlWriter.corners(box: TextBoxContent) = line("box") { point(box.start).point(box.end) }

    private fun LineValues.set(box: TextBoxContent, isNotSimulated: Boolean) {
        BoxForm.look.set(this, box.content.format)
        BoxForm.margins.set(this, box.margins)
        BoxForm.border.set(this, box.stroke)
        BoxForm.fill.set(this, box.fill)
        say(BoxForm.isNotSimulated, isNotSimulated)
    }

    private fun YamlWriter.picture(item: Picture) {
        text("picture", files.nameOf(item.content))
        val values = valuesOf(item, PictureForm, named)
        values[PictureForm.at] = item.at
        values.say(PictureForm.scale, item.scale, 1.0)
        values.say(PictureForm.rotation, item.rotation.cleaned(), Angle.ZERO)
        values.say(PictureForm.opacity, item.opacity, 1.0)
        line("at") { write(values) }
        notes(item.properties)
    }

    private fun YamlWriter.table(item: TextTable) {
        text("table", PLAIN_TABLE)
        val values = valuesOf(item, TableForm, named)
        values[TableForm.at] = item.at
        values.say(TableForm.isUpright, item.isUpright)
        line("at") { write(values) }
        line("columns") { item.columnWidths.forEach { length(it) } }
        line("rows") { item.rowHeights.forEach { length(it) } }
        val border = LineValues(BORDER_FORM)
        border.say(BORDER_FORM.hasNoFirst, !item.hasBorder)
        border.say(BORDER_FORM.hasNoSecond, !item.hasHeaderLine)
        BORDER_FORM.stroke.set(border, item.border)
        written("border", border)
        val lines = LineValues(SEPARATOR_FORM)
        lines.say(SEPARATOR_FORM.hasNoFirst, !item.hasRowLines)
        lines.say(SEPARATOR_FORM.hasNoSecond, !item.hasColumnLines)
        SEPARATOR_FORM.stroke.set(lines, item.separators)
        written("lines", lines)
        cells(item)
        notes(item.properties)
    }

    /** How a cell looks, but for what is only its own. */
    private fun lookOf(cell: TableCell, usualAngle: Angle): LineValues {
        val content: StyledText = cell.box.content
        val values = LineValues(BoxForm)
        val inTable = content.format.copy(angle = (content.format.angle - usualAngle).cleaned())
        values.set(cell.box.copy(content = content.copy(format = inTable)), cell.isExcludedFromSimulation)
        values.say(BoxForm.isLocked, cell.isLocked)
        values[BoxForm.id] = cell.id.takeIf { it in named }
        return values
    }

    private fun YamlWriter.cells(table: TextTable) {
        val angle = if (table.isUpright) Angle.QUARTER else Angle.ZERO
        val looks = table.cells.map { lookOf(it, angle) }
        val said = looks.mapIndexed { i, look -> look.said() + table.cells[i].box.content.format.face }
        val usual = said.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key?.let(said::indexOf) ?: return
        val face = table.cells[usual].box.content.format.face
        written("look", looks[usual])
        face?.let { text("font", it) }
        list("cells", table.cells.chunked(table.columnCount)) { row -> textsItem(row.map { it.box.content.text }) }
        val laidOut = table.laidOut().cells
        section("other cells") {
            table.cells.forEachIndexed { i, cell ->
                val isPlaced = cell.box.start == laidOut[i].box.start && cell.box.end == laidOut[i].box.end
                val isPlain = cell.columnSpan == 1 && cell.rowSpan == 1 && cell.box.content.link.isEmpty() && cell.properties.isEmpty()
                if (isPlaced && isPlain && said[i] == said[usual]) return@forEachIndexed
                item {
                    line("cell") { whole(i / table.columnCount + 1L).whole(i % table.columnCount + 1L) }
                    otherCell(cell, isPlaced, looks[i].takeIf { said[i] != said[usual] }, face)
                }
            }
        }
    }

    /** Writes a cell that is not as most are: its corners where it is not in its place, its [look] where that is its own. */
    private fun YamlWriter.otherCell(cell: TableCell, isPlaced: Boolean, look: LineValues?, usualFace: String?) {
        val content = cell.box.content
        if (cell.columnSpan != 1 || cell.rowSpan != 1) {
            line("covers") { whole(cell.rowSpan.toLong()).whole(cell.columnSpan.toLong()) }
        }
        if (!isPlaced) corners(cell.box)
        look?.let { written("look", it) }
        if (content.format.face != usualFace) text("font", content.format.face.orEmpty())
        if (content.link.isNotEmpty()) text("link", content.link)
        notes(cell.properties)
    }
}

/** Where a drawing comes in its list: shapes before texts, and those before the rest, each by its place. */
private data class SchematicPlace(val kind: Int, val at: Point) : Comparable<SchematicPlace> {
    override fun compareTo(other: SchematicPlace): Int = compareValuesBy(this, other, { it.kind }, { it.at })
}

internal const val PLAIN_TABLE = "texts"
