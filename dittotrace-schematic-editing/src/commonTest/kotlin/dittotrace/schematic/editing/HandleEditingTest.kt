package dittotrace.schematic.editing

import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Margins
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.toList
import dittotrace.handles.HandleId
import dittotrace.model.Command
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.schematic.Drawing
import dittotrace.schematic.Line
import dittotrace.schematic.NoConnect
import dittotrace.schematic.RuleArea
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetSide
import dittotrace.schematic.TableCell
import dittotrace.schematic.TextBox
import dittotrace.schematic.TextBoxContent
import dittotrace.schematic.TextTable
import dittotrace.schematic.TopSheet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val PATH = "a.kicad_sch"
private const val MIL = 254

private fun at(x: Int, y: Int) = Point(x * MIL, y * MIL)

class HandleEditingTest {
    private fun schematicOf(vararg items: SchematicItem) =
        Schematic(mapOf(PATH to sheetOf(items.asList())), listOf(TopSheet(Uuid.random(), PATH)))

    private fun Schematic.after(command: Command<Schematic>): Schematic = assertIs<Outcome.Done<Schematic>>(command.applyTo(this)).design

    private val Schematic.items get() = files.getValue(PATH).items

    private inline fun <reified T : SchematicItem> Schematic.the(): T = items.items.filterIsInstance<T>().single()

    private fun side(index: Int) = HandleId(index, isSide = true)

    /** The first item after its handle [id] was brought [to] a point. */
    private inline fun <reified T : SchematicItem> T.with(id: HandleId, to: Point): T {
        val schematic = schematicOf(this)
        return schematic.after(MoveHandle(PATH, schematic.items.handles[0], id, to, Uuid.NIL)).the()
    }

    private fun drawing(figure: Figure) = Drawing(Uuid.random(), Graphic(figure))

    private fun note(a: Point, b: Point) = Line(Uuid.random(), Line.Kind.NOTE, a, b)

    private fun box(text: String, angle: Angle = Angle.ZERO) =
        TextBoxContent(StyledText(text, TextFormat(at(50, 50), angle = angle)), at(0, 0), at(1000, 500), Margins(0, 0, 0, 0))

    @Test
    fun aRectangleKeepsAnInchOverAThousandOfSize() {
        val rectangle = drawing(Figure.Rectangle(at(0, 0), at(300, 200)))
        assertEquals(Figure.Rectangle(at(299, 199), at(300, 200)), rectangle.with(HandleId(0), at(900, 900)).graphic.figure)
        assertEquals(Figure.Rectangle(at(0, 0), at(500, 200)), rectangle.with(side(1), at(500, 900)).graphic.figure)
    }

    @Test
    fun drawnLinesThatMeetGoTogether() {
        val schematic = schematicOf(note(at(0, 0), at(100, 0)), note(at(200, 50), at(100, 0)), wire(100 * MIL, 0, 100 * MIL, 100 * MIL))
        val moved = schematic.after(MoveHandle(PATH, schematic.items.handles[0], HandleId(1), at(120, 30), Uuid.NIL))
        val lines = moved.items.items.filterIsInstance<Line>()
        assertEquals(listOf(at(120, 30), at(120, 30), at(100, 100)), lines.map { it.end })
        assertNull(viewOf(schematic).handles(schematic.items.handles[2]))
    }

    @Test
    fun aSheetStaysAroundItsPinsAndTakesTheirWiresAlong() {
        val sheet = part(0, 0, 1000 * MIL, 1000 * MIL, at(1000, 400) to SheetSide.RIGHT, at(0, 300) to SheetSide.LEFT)
        val schematic = schematicOf(sheet, wire(1000 * MIL, 400 * MIL, 1500 * MIL, 400 * MIL), NoConnect(Uuid.random(), at(0, 300)))
        val item = schematic.items.handles[0]
        val wide = schematic.after(MoveHandle(PATH, item, side(1), at(1200, 0), Uuid.NIL))
        assertEquals(at(1200, 1000), wide.the<Sheet>().size)
        assertEquals(listOf(at(1200, 400) to at(1500, 400)), wide.files.getValue(PATH).lines)
        assertEquals(at(0, 300), wide.the<NoConnect>().at)
        val left = schematic.after(MoveHandle(PATH, item, side(3), at(-100, 0), Uuid.NIL))
        assertEquals(at(-100, 300) to at(-100, 300), left.the<NoConnect>().at to left.the<Sheet>().pins[1].at)
        val low = schematic.after(MoveHandle(PATH, item, side(2), at(0, 10), Uuid.NIL)).the<Sheet>()
        assertTrue(low.size.y in at(0, 400).y..at(0, 600).y && low.size.y % (50 * MIL) == 0, "${low.size}")
        assertEquals(listOf(at(1000, 400), at(0, 300)), low.pins.map { it.at })
        val narrow = schematic.after(MoveHandle(PATH, item, side(1), at(10, 0), Uuid.NIL)).the<Sheet>()
        assertEquals(at(500, 1000), narrow.size)
    }

    @Test
    fun aBoxKeepsRoomForItsText() {
        val empty = TextBox(Uuid.random(), box("")).with(side(2), at(0, 1))
        assertEquals(at(1000, 1), empty.box.end)
        val full = TextBox(Uuid.random(), box("text")).with(side(2), at(0, 1))
        assertTrue(full.box.end.y >= at(0, 50).y, "${full.box.end}")
    }

    @Test
    fun cellsOfTablesSizeTheirColumnsAndRows() {
        for (angle in listOf(Angle.ZERO, Angle.QUARTER)) {
            val cells = List(4) { TableCell(Uuid.random(), box("", angle), columnSpan = if (it == 0) 2 else 1) }
            val table = TextTable(Uuid.random(), listOf(at(100, 0).x, at(100, 0).x), listOf(at(50, 0).x, at(50, 0).x), cells).laidOut()
            val handles = table.cellHandles(0, 0)
            val isUpright = angle != Angle.ZERO
            assertEquals(if (isUpright) at(25, -200) else at(200, 25), handles.all[0].at)
            val wide = handles.moved(HandleId(0), if (isUpright) at(7, -250) else at(250, 7))
            assertEquals(listOf(at(100, 0).x, at(150, 0).x) to table.rowHeights, wide.columnWidths to wide.rowHeights)
            val high = table.cellHandles(1, 1).moved(HandleId(1), if (isUpright) at(130, -150) else at(150, 130))
            assertEquals(table.columnWidths to listOf(at(50, 0).x, at(80, 0).x), high.columnWidths to high.rowHeights)
            assertEquals(wide, handles.shifted(setOf(HandleId(0)), if (isUpright) at(0, -50) else at(50, 0)))
            val schematic = schematicOf(table)
            val resize = ResizeTable(PATH, schematic.items.handles[0], wide.columnWidths, wide.rowHeights, Uuid.NIL)
            assertEquals(wide, schematic.after(resize).the())
            assertIs<Outcome.Refused>(resize.copy(rowHeights = listOf(1)).applyTo(schematic))
        }
    }

    @Test
    fun rowsAndColumnsOfTablesComeAndGo() {
        for (angle in listOf(Angle.ZERO, Angle.QUARTER)) {
            val cells = "abcd".map { TableCell(Uuid.random(), box("$it", angle)) }
            val table = TextTable(Uuid.random(), listOf(at(100, 0).x, at(120, 0).x), listOf(at(50, 0).x, at(60, 0).x), cells).laidOut()
            val schematic = schematicOf(table)
            val item = schematic.items.handles[0]
            fun changed(change: TableChange) = schematic.after(ChangeTable(PATH, item, change, Uuid.NIL))
            val left = changed(TableChange.Remove(columns = setOf(0))).the<TextTable>()
            assertEquals(listOf("b", "d") to table.at, left.cells.map { it.box.content.text } to left.at)
            val more = changed(TableChange.AddRow(0, like = 1)).the<TextTable>()
            assertEquals(6 to table.at, more.cells.distinctBy { it.id }.size to more.at)
            assertEquals(emptyList(), changed(TableChange.Remove(rows = setOf(0, 1))).items.items)
            val merged = changed(TableChange.Merge(0..1, 1..1)).the<TextTable>()
            assertEquals("c\nd" to table.cell(1, 1).box.end, merged.cell(1, 0).box.let { it.content.text to it.end })
            assertEquals("a", changed(TableChange.Paste(table, 1, 1)).the<TextTable>().cell(1, 1).box.content.text)
            assertIs<Outcome.Refused>(ChangeTable(PATH, item, TableChange.AddRow(3, 0), Uuid.NIL).applyTo(schematic))
        }
    }

    @Test
    fun cornersAreAddedAndTakenAway() {
        fun line(isClosed: Boolean, points: List<Point>) = Figure.Polygon(Polyline(points, closed = isClosed))
        val open = drawing(line(isClosed = false, listOf(at(0, 0), at(100, 0), at(100, 100))))
        val schematic = schematicOf(open)
        val item = schematic.items.handles[0]
        val more = schematic.after(AddCorner(PATH, item, at(0, 40), Uuid.NIL))
        assertEquals(line(isClosed = false, listOf(at(0, 0), at(0, 40), at(100, 0), at(100, 100))), more.the<Drawing>().graphic.figure)
        val two = schematic.after(RemoveCorner(PATH, item, 1, Uuid.NIL))
        assertEquals(line(isClosed = false, listOf(at(0, 0), at(100, 100))), two.the<Drawing>().graphic.figure)
        assertIs<Outcome.Refused>(RemoveCorner(PATH, item, 1, Uuid.NIL).applyTo(two))
        val area = schematicOf(RuleArea(Uuid.random(), Graphic(line(isClosed = true, listOf(at(0, 0), at(100, 0), at(100, 100))))))
        assertIs<Outcome.Refused>(RemoveCorner(PATH, area.items.handles[0], 1, Uuid.NIL).applyTo(area))
        val round = area.after(AddCorner(PATH, area.items.handles[0], at(40, 60), Uuid.NIL)).the<RuleArea>().outline
        assertEquals(line(isClosed = true, listOf(at(0, 0), at(100, 0), at(100, 100), at(40, 60))), round)
    }

    @Test
    fun theSidesOfAnOpenLineEndWhereItDoes() {
        val open = drawing(Figure.Polygon(Polyline(listOf(at(0, 0), at(100, 0), at(100, 100)), closed = false)))
        assertEquals(5, viewOf(schematicOf(open)).let { it.handles(it.file.items.handles[0])!!.all.size })
        val figure = open.with(side(0), at(70, -20)).graphic.figure as Figure.Polygon
        assertEquals(listOf(at(0, -20), at(100, -20), at(100, 100)), figure.line.points.toList())
    }
}
