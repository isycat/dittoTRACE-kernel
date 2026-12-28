package dittotrace.schematic.format

import dittotrace.drawing.Figure
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.drawing.format.Entries
import dittotrace.drawing.format.FigureKind
import dittotrace.drawing.format.FileShelf
import dittotrace.drawing.format.GivenIds
import dittotrace.drawing.format.IdMixer
import dittotrace.drawing.format.LINE
import dittotrace.drawing.format.OUTLINE
import dittotrace.drawing.format.only
import dittotrace.drawing.format.outline
import dittotrace.drawing.format.values
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.schematic.AreaInstance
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
import dittotrace.yaml.YamlNode
import dittotrace.yaml.read

/** Reads what is drawn on the sheet [sheet]. Pictures are on the shelf [files]. */
internal class DrawingReader(private val sheet: Uuid, private val ids: GivenIds, private val files: FileShelf) {
    private fun id(given: Uuid?, kind: Int, mix: IdMixer.() -> Unit): Uuid =
        ids.unique(given ?: IdMixer(IdMixer.Kind.DRAWING).add(sheet).add(kind).apply(mix).id())

    fun drawing(node: YamlNode): SchematicItem {
        if (!node.hasEntries) return shape(node, null)
        val entries = Entries(node)
        val item = when {
            LINE in entries -> shape(entries.need(LINE), entries)
            "text" in entries -> note(entries)
            "text box" in entries -> box(entries)
            "picture" in entries -> picture(entries)
            "table" in entries -> table(entries)
            else -> node.fail("It should say here what is drawn: a line, a text, a text box, a picture or a table")
        }
        entries.finish()
        return item
    }

    /** What the line of a shape says, and the figure that this gives with the outline in the [entries]. */
    private class Shape(node: YamlNode, entries: Entries?) {
        val form: ShapeForm
        val values: LineValues
        val figure: Figure

        init {
            val line = node.line()
            val (kind, form) = ShapeForm.ALL.entries.find { line.startsWith(it.value.start) }
                ?: line.fail("'${line.word()}' is nothing that can be drawn")
            this.form = form
            values = line.read(LineValues(form))
            line.finish()
            val outline = if (kind.hasOutline) entries?.take(OUTLINE)?.outline(kind == FigureKind.POLYGON) else null
            if (kind.hasOutline && outline == null) node.fail("There should be an outline beside the line of a ${kind.word}")
            figure = form.figure.get(values, outline)
        }

        val graphic = form.graphic.get(values, figure)
        val isLocked = form.isLocked in values
    }

    private fun shape(node: YamlNode, entries: Entries?): SchematicItem {
        val shape = Shape(node, entries)
        val figure = shape.figure
        val graphic = shape.graphic
        val id = id(shape.values[shape.form.id], SHAPE) { add(figure) }
        val notes = entries?.notes().orEmpty()
        if (figure !is Figure.Segment) return Drawing(id, graphic, shape.isLocked, notes)
        return Line(
            id,
            Line.Kind.NOTE,
            figure.start,
            figure.end,
            graphic.stroke,
            graphic.startEnding,
            graphic.endEnding,
            shape.isLocked,
            notes,
        )
    }

    fun area(node: YamlNode): RuleArea {
        val entries = Entries(node)
        val line = entries.need(LINE)
        val shape = Shape(line, entries)
        if (shape.figure !is Figure.Polygon) line.fail("An area is a polygon")
        val attributes = entries.attributes()
        return RuleArea(
            id(shape.values[shape.form.id], AREA) { add(shape.figure) },
            shape.graphic,
            attributes,
            entries.showings("", "", 1, attributes).map { AreaInstance(it.path, "", it.variants) },
            shape.isLocked,
            entries.notes(),
        ).also { entries.finish() }
    }

    private fun Entries.styled(key: String, look: (face: String?) -> TextFormat): StyledText =
        StyledText(need(key).text(), look(take("font")?.text()), text("link"))

    private fun note(entries: Entries): Note {
        val form = NoteForm
        val values = entries.need("at").values(LineValues(form))
        val at = checkNotNull(values[form.at])
        val content = entries.styled("text") { form.look.format(values, it) }
        return Note(
            id(values[form.id], TEXT) { add(at).add(content.text) },
            content,
            at,
            form.isNotSimulated in values,
            form.isLocked in values,
            entries.notes(),
        )
    }

    private fun Entries.corners(): Pair<Point, Point>? = take("box")?.only { point() to point() }

    private fun LineValues.box(content: StyledText, corners: Pair<Point, Point>) = TextBoxContent(
        content,
        corners.first,
        corners.second,
        BoxForm.margins.get(this),
        BoxForm.border.get(this),
        BoxForm.fill.get(this),
    )

    private fun box(entries: Entries): TextBox {
        val name = entries.need("text box")
        val corners = entries.corners() ?: name.fail("A text box needs a 'box:' with two corners")
        val values = entries.values("look", LineValues(BoxForm))
        val content = StyledText(name.text(), BoxForm.look.format(values, entries.take("font")?.text()), entries.text("link"))
        return TextBox(
            id(values[BoxForm.id], BOX) { add(corners.first).add(corners.second).add(content.text) },
            values.box(content, corners),
            BoxForm.isNotSimulated in values,
            BoxForm.isLocked in values,
            entries.notes(),
        )
    }

    private fun picture(entries: Entries): Picture {
        val name = entries.need("picture")
        val content = files.find(name.text()) ?: name.fail("There is no file '${name.text()}' in this project")
        val form = PictureForm
        val values = entries.need("at").values(LineValues(form))
        val at = checkNotNull(values[form.at])
        return Picture(
            id(values[form.id], PICTURE) { add(at) },
            at,
            content,
            values[form.scale] ?: 1.0,
            values[form.rotation] ?: Angle.ZERO,
            values[form.opacity] ?: 1.0,
            form.isLocked in values,
            entries.notes(),
        )
    }

    private fun table(entries: Entries): TextTable {
        val kind = entries.need("table")
        if (kind.text() != PLAIN_TABLE) kind.fail("There is no such table")
        val place = entries.need("at").values(LineValues(TableForm))
        val at = checkNotNull(place[TableForm.at])
        val id = id(place[TableForm.id], TABLE) { add(at) }
        val border = entries.values("border", LineValues(BORDER_FORM))
        val lines = entries.values("lines", LineValues(SEPARATOR_FORM))
        val widths = entries.lengths("columns")
        val heights = entries.lengths("rows")
        return TextTable(
            id,
            widths,
            heights,
            CellReader(entries, id, at, TableForm.isUpright in place).cells(widths, heights),
            BORDER_FORM.hasNoFirst !in border,
            BORDER_FORM.hasNoSecond !in border,
            BORDER_FORM.stroke.get(border),
            SEPARATOR_FORM.hasNoFirst !in lines,
            SEPARATOR_FORM.hasNoSecond !in lines,
            SEPARATOR_FORM.stroke.get(lines),
            TableForm.isLocked in place,
            entries.notes(),
        )
    }

    private fun Entries.lengths(key: String): List<Int> = need(key).line().let { line ->
        buildList { while (!line.isAtEnd) add(line.length()) }
    }

    /** Reads the cells of the table [table], which starts at [at]. */
    private inner class CellReader(
        private val entries: Entries,
        private val table: Uuid,
        private val at: Point,
        private val isUpright: Boolean,
    ) {
        private val angle = if (isUpright) Angle.QUARTER else Angle.ZERO
        private val look = entries.values("look", LineValues(BoxForm))
        private val face = entries.take("font")?.text()

        private fun cell(i: Int, text: String, own: LineValues = look, face: String? = this.face): TableCell {
            val format = BoxForm.look.format(own, face)
            return TableCell(
                own[BoxForm.id] ?: IdMixer(IdMixer.Kind.DRAWING).add(table).add(i).id(),
                own.box(StyledText(text, format.copy(angle = format.angle + angle)), at to at),
                isExcludedFromSimulation = BoxForm.isNotSimulated in own,
                isLocked = BoxForm.isLocked in own,
            )
        }

        fun cells(widths: List<Int>, heights: List<Int>): List<TableCell> {
            val rows = entries.take("cells") ?: return emptyList()
            val texts = ArrayList<String>()
            rows.items { row ->
                val cells = row.texts()
                if (cells.size != widths.size) row.fail("There are ${cells.size} cells in this row, and ${widths.size} columns")
                texts += cells
            }
            if (texts.size != widths.size * heights.size) rows.fail("There should be ${heights.size} rows of cells")
            val cells = texts.mapIndexedTo(ArrayList()) { i, text -> cell(i, text) }
            val placed = HashMap<Int, Pair<Point, Point>>()
            entries.take("other cells")?.items { node ->
                val other = Entries(node)
                val (row, column) = other.need("cell").only { whole() to whole() }
                if (row !in 1..heights.size || column !in 1..widths.size) node.fail("There is no cell $row $column in this table")
                val i = (row.toInt() - 1) * widths.size + column.toInt() - 1
                other.corners()?.let { placed[i] = it }
                cells[i] = other(other, i, texts[i])
                other.finish()
            }
            val laidOut = TextTable(table, widths, heights, cells).laidOut(isUpright).cells
            return cells.mapIndexed { i, cell ->
                val (start, end) = placed[i] ?: laidOut[i].box.let { it.start to it.end }
                cell.copy(box = cell.box.copy(start = start, end = end))
            }
        }

        private fun other(other: Entries, i: Int, text: String): TableCell {
            val (rows, columns) = other.take("covers")?.only { whole().toInt() to whole().toInt() } ?: (1 to 1)
            val own = other.take("look")?.values(LineValues(BoxForm)) ?: look
            val font = other.take("font")?.text().let { if (it == null) face else it.ifEmpty { null } }
            val cell = cell(i, text, own, font)
            return cell.copy(
                box = cell.box.copy(content = cell.box.content.copy(link = other.text("link"))),
                columnSpan = columns,
                rowSpan = rows,
                properties = other.notes(),
            )
        }
    }

    /** Numbers that keep the ids of different kinds of drawings apart. They can never change. */
    private companion object {
        const val SHAPE = 0
        const val AREA = 1
        const val TEXT = 2
        const val BOX = 3
        const val PICTURE = 4
        const val TABLE = 5
    }
}
