package dittotrace.schematic.snapping

import dittotrace.expressions.Surroundings
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.schematic.Drawing
import dittotrace.schematic.Group
import dittotrace.schematic.Junction
import dittotrace.schematic.Label
import dittotrace.schematic.Line
import dittotrace.schematic.Note
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Symbol
import dittotrace.schematic.files.loadSchematicProject
import dittotrace.schematic.view.SheetView
import dittotrace.snapping.DragOrigin
import dittotrace.snapping.EvenGrid
import dittotrace.snapping.SnapRange
import dittotrace.snapping.SnapSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A point in tenths of a millimetre. */
private fun at(x: Int, y: Int) = Point(x * 1000, y * 1000)

class SheetSnappingTest {
    private val view by lazy { viewOf(SHEET) }
    private val range = SnapRange(10_000.0, 10_000, 3_000)
    private val grid = EvenGrid(at(100, 100))
    private val free = SheetQuery(Point.ZERO, range)

    private inline fun <reified T : SchematicItem> handles(crossinline of: (T) -> Boolean = { true }): List<Int> =
        view.file.items.handles.filter { handle -> (view.file.items[handle] as? T)?.let(of) == true }.toList()

    private fun snap(p: Point, targets: SheetTargets = SheetTargets(), moving: List<Int> = emptyList(), withGrid: Boolean = false) =
        SheetSnapping(view, moving, targets).snap(free.copy(at = p, grid = grid.takeIf { withGrid }))

    @Test
    fun pinsAndEndsOfWiresGoBeforeTheGrid() {
        assertEquals(at(100, 200), snap(at(103, 196), SheetTargets(connections = false), withGrid = true).at)
        val pin = snap(at(511, 547), withGrid = true)
        assertEquals(at(508, 546) to handles<Symbol>(), pin.at to pin.items)
        val wire = snap(at(303, 1003))
        assertEquals(at(301, 1001) to handles<Line>(), wire.at to wire.items)
    }

    @Test
    fun aSymbolIsHeldByItsPlaceButNotSnappedToThere() {
        val symbol = handles<Symbol>()
        assertEquals(at(512, 510), snap(at(512, 510)).at)
        val snapping = SheetSnapping(view, symbol)
        assertEquals(at(508, 508), snapping.dragOrigin(at(512, 510), cornerReach = 5_000).at)
        val pin = snapping.dragOrigin(at(510, 540), cornerReach = 5_000)
        assertEquals(at(508, 546) to SnapSource.Held.Anchor, pin.at to pin.held)
    }

    @Test
    fun wiresAreMetOnTheGrid() {
        assertEquals(at(400, 1001), snap(at(420, 1004), withGrid = true).at)
        assertEquals(at(420, 1001), snap(at(420, 1004)).at)
        assertEquals(at(420, 1004), snap(at(420, 1004), SheetTargets(curves = false)).at)
    }

    @Test
    fun onlyChosenKindsAreSnappedTo() {
        val corner = at(1500, 1500)
        assertEquals(corner, snap(at(1503, 1498), SheetTargets(connections = false)).at)
        assertEquals(at(1503, 1498), snap(at(1503, 1498), SheetTargets(graphics = false)).at)
        assertEquals(at(303, 1003), snap(at(303, 1003), SheetTargets(connections = false)).at)
    }

    @Test
    fun whatIsMovedIsNotSnappedToNorAreMembersOfMovedGroups() {
        assertEquals(at(1503, 1498), snap(at(1503, 1498), moving = handles<Drawing>()).at)
        val group = handles<Group>()
        assertEquals(at(2002, 2002), snap(at(2002, 2002), moving = group).at)
        assertEquals(at(2000, 2000), snap(at(2002, 2002)).at)
        assertEquals(setOf(GridUse.WIRES, GridUse.TEXTS), view.file.gridUses(group))
    }

    @Test
    fun whatWasSnappedToIsLetGoOfFartherOff() {
        val snapping = SheetSnapping(view, targets = SheetTargets(curves = false))
        val end = at(301, 1001)
        val first = snapping.snap(free.copy(at = end))
        val out = Point(-(range.release - 1), 0)
        assertEquals(end, snapping.snap(free.copy(at = end + out), first).at)
        assertEquals(end + out, snapping.snap(free.copy(at = end + out)).at)
    }

    @Test
    fun symbolsLineUpByTheirPins() {
        val label = handles<Label>()
        val at = at(1200, 549)
        assertEquals(at, snap(at, moving = label).at)
        val targets = SheetTargets(curves = false, layout = true, area = Box(0, 0, 2_900_000, 2_000_000))
        val grip = DragOrigin(at(1200, 800), SnapSource.Held.Anchor)
        assertEquals(at(1200, 546), SheetSnapping(view, label, targets).snap(free.copy(at = at, grip = grip)).at)
    }

    @Test
    fun symbolsLineUpByEachPin() {
        val label = handles<Label>()
        val targets = SheetTargets(curves = false, layout = true, area = Box(0, 0, 2_900_000, 2_000_000))
        val grip = DragOrigin(at(1200, 800), SnapSource.Held.Anchor)
        for (pin in listOf(at(1200, 470), at(1200, 546))) {
            assertEquals(pin, SheetSnapping(view, label, targets).snap(free.copy(at = pin + Point(0, 300), grip = grip)).at)
        }
    }

    @Test
    fun fieldsOfASymbolDoNotCountWhereItLinesUp() {
        val targets = SheetTargets(curves = false, layout = true)
        val grip = DragOrigin(at(1200, 800), SnapSource.Held.Anchor)
        fun places(view: SheetView): List<Point> = (400..620 step 7).map { y ->
            SheetSnapping(view, handles<Label>(), targets).snap(free.copy(at = at(1200, y), grip = grip)).at
        }
        val near = places(view)
        assertTrue(near.indices.any { near[it] != at(1200, 400 + 7 * it) })
        assertEquals(near, places(viewOf(SHEET.replace("(at 53 50 0)", "(at 53 56 0)"))))
    }

    @Test
    fun eachKindOfItemHasItsGrid() {
        assertEquals(setOf(GridUse.TEXTS), view.file.gridUses(handles<Note>()))
        assertEquals(setOf(GridUse.WIRES), view.file.gridUses(handles<Line>()))
        assertEquals(setOf(GridUse.WIRES), view.file.gridUses(handles<Junction>()))
        assertEquals(setOf(GridUse.GRAPHICS), view.file.gridUses(handles<Drawing>()))
        assertEquals(setOf(GridUse.CONNECTED), view.file.gridUses(handles<Symbol>() + handles<Label>()))
        val lines = viewOf(SHEET.replace("(wire (pts", "(polyline (pts")).file
        val line = lines.items.handles.single { (lines.items[it] as? Line)?.kind == Line.Kind.NOTE }
        assertEquals(setOf(GridUse.GRAPHICS), lines.gridUses(listOf(line)))
    }

    @Test
    fun textsHoldADragOnlyWithNothingToWire() {
        val note = handles<Note>()
        val junction = handles<Junction>()
        assertEquals(at(2100, 2000), SheetSnapping(view, note).dragOrigin(at(2090, 2000), 5_000).at)
        assertEquals(at(2000, 2000), SheetSnapping(view, note + junction).dragOrigin(at(2090, 2000), 5_000).at)
        assertTrue(note.isNotEmpty() && junction.isNotEmpty())
    }

    private companion object {
        object NoSurroundings : Surroundings {
            override fun now(): Long = 0

            override fun clockOffset(time: Long): Int = 0

            override fun random(): Double = 0.0
        }

        fun viewOf(text: String): SheetView {
            val schematic = checkNotNull(
                loadSchematicProject("a.kicad_sch") { path ->
                    text.encodeToByteArray().takeIf { path == "a.kicad_sch" }
                },
            ).schematic
            return SheetView(schematic.hierarchy.places.first().path, NoSurroundings).also { it.update(schematic) }
        }

        val SHEET = """
            (kicad_sch (version 20260101) (generator "test") (uuid "00000000-0000-0000-0000-000000000001") (paper "A4")
              (lib_symbols (symbol "Device:R" (pin_numbers (hide yes)) (in_bom yes) (on_board yes)
                (property "Reference" "R" (at 2 0 90) (effects (font (size 1.27 1.27))))
                (property "Value" "R" (at 0 0 90) (effects (font (size 1.27 1.27))))
                (symbol "R_0_1" (rectangle (start -1 -2.5) (end 1 2.5) (stroke (width 0.25) (type default)) (fill (type none))))
                (symbol "R_1_1"
                  (pin passive line (at 0 3.8 270) (length 1.3) (name "~" (effects (font (size 1 1))))
                    (number "1" (effects (font (size 1 1)))))
                  (pin passive line (at 0 -3.8 90) (length 1.3) (name "~" (effects (font (size 1 1))))
                    (number "2" (effects (font (size 1 1)))))
                )))
              (wire (pts (xy 30.1 100.1) (xy 60.1 100.1)) (stroke (width 0) (type default)) (uuid "00000000-0000-0000-0000-000000000002"))
              (rectangle (start 150 150) (end 170 160) (stroke (width 0) (type default)) (fill (type none))
                (uuid "00000000-0000-0000-0000-000000000003"))
              (junction (at 200 200) (diameter 0) (color 0 0 0 0) (uuid "00000000-0000-0000-0000-000000000004"))
              (text "note" (exclude_from_sim no) (at 210 200 0) (effects (font (size 1.27 1.27)))
                (uuid "00000000-0000-0000-0000-000000000005"))
              (label "net" (at 120 80 0) (effects (font (size 1.27 1.27))) (uuid "00000000-0000-0000-0000-000000000006"))
              (group "g" (uuid "00000000-0000-0000-0000-000000000007")
                (members "00000000-0000-0000-0000-000000000004" "00000000-0000-0000-0000-000000000005"))
              (symbol (lib_id "Device:R") (at 50.8 50.8 0) (unit 1) (in_bom yes) (on_board yes)
                (uuid "00000000-0000-0000-0000-000000000008")
                (property "Reference" "R1" (at 53 50 0) (effects (font (size 1.27 1.27))))
                (property "Value" "R" (at 53 52 0) (effects (font (size 1.27 1.27)))))
              (sheet_instances (path "/" (page "1"))))
        """.trimIndent()
    }
}
