package dittotrace.schematic.editing

import dittotrace.geometry.Point
import dittotrace.model.Command
import dittotrace.model.Document
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.schematic.Group
import dittotrace.schematic.Label
import dittotrace.schematic.Line
import dittotrace.schematic.NoConnect
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetFile
import dittotrace.schematic.SheetSide
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolOrientation
import dittotrace.schematic.TopSheet
import dittotrace.schematic.connectivity.Connectivity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

private const val PATH = "a.kicad_sch"

class EditingTest {
    private fun schematicOf(vararg items: SchematicItem) =
        Schematic(mapOf(PATH to sheetOf(items.asList())), listOf(TopSheet(Uuid.random(), "A", PATH)))

    private val Schematic.sheet: SheetFile get() = files.getValue(PATH)

    private fun Schematic.after(command: Command<Schematic>): Schematic = assertIs<Outcome.Done<Schematic>>(command.applyTo(this)).design

    private fun line(x1: Int, y1: Int, x2: Int, y2: Int) = Point(x1, y1) to Point(x2, y2)

    private val pin = part(-100, -50, 100, 100, Point(0, 0) to SheetSide.RIGHT)

    @Test
    fun wiresAreDrawnFromPointToPoint() {
        val way = listOf(Point(0, 0), Point(50, 0), Point(100, 0), Point(80, 0), Point(80, 40), Point(80, 40))
        val drawn = schematicOf(wire(40, -30, 40, 0)).after(DrawWire(PATH, way, Uuid.NIL))
        assertEquals(listOf(line(0, 0, 40, 0), line(40, -30, 40, 0), line(40, 0, 80, 0), line(80, 0, 80, 40)), drawn.sheet.lines)
        assertEquals(listOf(Point(40, 0)), drawn.sheet.dots)
        assertIs<Outcome.Refused>(DrawWire(PATH, listOf(Point(1, 1), Point(1, 1)), Uuid.NIL).applyTo(drawn))
    }

    @Test
    fun deletedWireTakesItsDotAlong() {
        val tee = schematicOf(wire(0, 0, 50, 0), wire(50, 0, 90, 0), wire(50, 0, 50, 40), dot(50, 0))
        val handles = tee.sheet.items.handles
        val straight = tee.after(DeleteItems(PATH, setOf(handles[2]), Uuid.NIL)).sheet
        assertEquals(listOf(line(0, 0, 90, 0)), straight.lines)
        assertEquals(emptyList(), straight.dots)
        val open = tee.after(DeleteItems(PATH, setOf(handles[3]), Uuid.NIL)).sheet
        assertEquals(listOf(line(0, 0, 90, 0), line(50, 0, 50, 40)), open.lines)
        assertEquals(emptyList(), open.dots)
    }

    @Test
    fun groupsAreEditedAsAWhole() {
        val start = schematicOf(wire(0, 0, 50, 0), label("A", 0, 0), wire(0, 90, 50, 90))
        val (wire, label, other) = start.sheet.items.handles.toList()
        val inner = start.after(GroupItems(PATH, setOf(wire, label), Uuid.NIL))
        fun Schematic.groups() = sheet.items.handles.filter { sheet.items[it] is Group }
        val outer = inner.after(GroupItems(PATH, setOf(inner.groups().single(), other), Uuid.random()))
        val group = outer.groups().last()
        val moved = outer.after(MoveItems(PATH, setOf(group), Point(0, 7), Uuid.NIL))
        assertEquals(listOf(line(0, 7, 50, 7), line(0, 97, 50, 97)), moved.sheet.lines)
        assertEquals(emptyList(), outer.after(DeleteItems(PATH, setOf(group), Uuid.NIL)).sheet.items.items)
        val flat = outer.after(UngroupItems(PATH, setOf(inner.groups().single()), Uuid.NIL))
        assertEquals(3, (flat.sheet.items[flat.groups().single()] as Group).members.size)
    }

    @Test
    fun whatIsLockedOrGoneIsRefused() {
        val start = schematicOf(wire(0, 0, 50, 0).copy(isLocked = true))
        val handle = start.sheet.items.handles[0]
        assertEquals(listOf(handle), assertIs<Outcome.Refused>(MoveItems(PATH, setOf(handle), Point(1, 1), Uuid.NIL).applyTo(start)).items)
        assertIs<Outcome.Refused>(DeleteItems(PATH, setOf(99), Uuid.NIL).applyTo(start))
        assertIs<Outcome.Refused>(BreakWires("b", Point.ZERO, Uuid.NIL).applyTo(start))
    }

    @Test
    fun turnedSheetTakesTheCrossesOfItsPinsAlong() {
        val start = schematicOf(pin, NoConnect(Uuid.random(), Point.ZERO))
        val turned = start.after(TurnItems(PATH, setOf(start.sheet.items.handles[0]), SymbolOrientation.TURN_90, Point(-50, 0), Uuid.NIL))
        val at = turned.sheet.items.items.filterIsInstance<Sheet>().single().pins.single().at
        assertEquals(Point(-50, -50), at)
        assertEquals(at, turned.sheet.items.items.filterIsInstance<NoConnect>().single().at)
    }

    @Test
    fun wiresAreBrokenOnlyWhereTheyPass() {
        val start = schematicOf(wire(0, 0, 50, 0), wire(20, -30, 20, 30))
        assertEquals(4, start.after(BreakWires(PATH, Point(20, 0), Uuid.NIL)).sheet.lines.size)
        assertIs<Outcome.Refused>(BreakWires(PATH, Point(0, 0), Uuid.NIL).applyTo(start))
    }

    @Test
    fun swappedItemsTakeEachOthersPlace() {
        val start = schematicOf(label("A", 0, 0), label("B", 500, 0), label("C", 0, 500))
        val swapped = start.after(SwapItems(PATH, start.sheet.items.handles.asList(), Uuid.NIL))
        assertEquals(
            mapOf("A" to Point(500, 0), "B" to Point(0, 500), "C" to Point(0, 0)),
            swapped.sheet.items.items.filterIsInstance<Label>().associate { it.text to it.at },
        )
    }

    /** A symbol that is turned four times is where it was, with its fields. */
    @Test
    fun symbolTurnsFullCircle() {
        val start = kicadSchematic("issue12814_1")
        val path = start.hierarchy.places.first().file!!
        val file = start.files.getValue(path)
        val handle = file.items.handles.first { h -> (file.items[h] as? Symbol)?.let { it.areFieldsAutoplaced && it.unit == 2 } == true }
        val symbol = file.items[handle] as Symbol
        val document = Document(start)
        repeat(4) { document.run(TurnItems(path, setOf(handle), SymbolOrientation.TURN_90, symbol.at, Uuid.NIL)) }
        val after = document.current.files.getValue(path).items[handle] as Symbol
        assertEquals(symbol.orientation, after.orientation)
        assertEquals(symbol.fields.filter { it.isVisible }.map { it.at }, after.fields.filter { it.isVisible }.map { it.at })
        repeat(4) { document.undo() }
        assertEquals(start, document.current)
        val placed = start.after(PlaceFields(path, setOf(handle), Uuid.NIL)).files.getValue(path).items[handle] as Symbol
        assertTrue(placed.areFieldsAutoplaced)
    }

    @Test
    fun gridRoundsToTheNearestPoint() {
        val grid = Grid(Point(10, 10), Point(3, 0))
        assertEquals(Point(13, 10), grid.nearest(Point(12, 6)))
        assertEquals(Point(-7, 0), grid.nearest(Point(-8, 4)))
        assertEquals(Point(3, 10), grid.nearest(Point(-2, 5)))
    }

    private fun Schematic.sheetNets(): List<Set<String>> {
        val nets = Connectivity(NoSurroundings).update(this, "")
        val place = hierarchy.places.first()
        val pins = files.getValue(place.file!!).items.items.filterIsInstance<Sheet>().flatMap { sheet ->
            sheet.pins.map { sheet.name to it }
        }
        return pins.groupBy({ (_, pin) ->
            nets.netOf(place.path, pin.id)
        }, { (sheet, pin) -> "$sheet/${pin.name}" }).values.map { it.toSet() }
    }

    /** Whatever is aligned, and in whatever order: wires stay straight and go on joining the same pins. */
    @Test
    fun alignedSheetsKeepTheirWires() {
        val start = kicadSchematic("issue22864/Test_Move_Grid")
        val path = start.hierarchy.places.first().file!!
        val file = start.files.getValue(path)
        val sheets = file.items.handles.filter { file.items[it] is Sheet }
        val wires = file.items.handles.filter { file.items[it] is Line }
        assertTrue(sheets.size == 2 && wires.isNotEmpty())
        val nets = start.sheetNets()
        val choices = listOf(sheets + wires, sheets, sheets.take(1), sheets.drop(1), wires)
        val steps = listOf(12700, 6350, 25400, 1270)
        for ((step, choice) in steps.flatMap { step -> choices.map { step to it } }) {
            val aligned = start.after(AlignToGrid(path, choice.toSet(), Grid(step), Uuid.NIL))
            val after = aligned.files.getValue(path)
            assertTrue(after.lines.all { (a, b) -> a.x == b.x || a.y == b.y })
            assertEquals(nets, aligned.sheetNets(), "$step $choice")
            for (handle in choice.filter(sheets::contains)) {
                val sheet = after.items[handle] as Sheet
                for (p in sheet.pins.map { it.at } + sheet.at + (sheet.at + sheet.size)) assertEquals(Grid(step).nearest(p), p)
            }
        }
        for (step in steps) {
            val first = start.after(AlignToGrid(path, setOf(sheets[0]), Grid(step), Uuid.NIL))
            assertEquals(nets, first.after(AlignToGrid(path, setOf(sheets[1]), Grid(step), Uuid.NIL)).sheetNets())
        }
    }

    /** Whatever symbol of a sheet moves, no net comes apart. */
    @Test
    fun movedSymbolsStayConnected() {
        val start = kicadSchematic("netlists/video/muxdata")
        val path = start.hierarchy.places.first().file!!
        val file = start.files.getValue(path)
        val symbols = file.items.handles.filter { file.items[it] is Symbol }
        for (handle in symbols.take(20)) {
            val connectivity = Connectivity(NoSurroundings)
            connectivity.update(start, "")
            val moved = start.after(MoveItems(path, setOf(handle), Point(25400, -38100), Uuid.NIL))
            assertNotEquals(start, moved)
            assertEquals(emptyList(), connectivity.update(moved, "").changes.split)
        }
    }
}
