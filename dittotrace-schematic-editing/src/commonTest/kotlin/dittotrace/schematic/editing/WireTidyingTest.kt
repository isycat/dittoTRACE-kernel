package dittotrace.schematic.editing

import dittotrace.drawing.Stroke
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.schematic.Group
import dittotrace.schematic.Line
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.files.loadSchematicProject
import dittotrace.testkit.kicadFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WireTidyingTest {
    private fun tidied(vararg items: SchematicItem) = sheetOf(items.asList()).edited {
        touchAll()
        tidy()
    }

    private fun line(x1: Int, y1: Int, x2: Int, y2: Int) = Point(x1, y1) to Point(x2, y2)

    @Test
    fun dotStaysWhereUnbrokenWiresCross() {
        val first = tidied(wire(-100, 0, 100, 0), wire(0, -100, 0, 100), wire(20, -100, 20, 100), dot(0, 0))
        assertEquals(listOf(Point.ZERO), first.dots)
        val second = first.edited {
            addJunction(Point(20, 0))
            tidy()
        }
        assertEquals(listOf(Point.ZERO, Point(20, 0)), second.dots)
        assertEquals(4, SheetDraft(second, Uuid.NIL).run { linesNear(Point(20, 0).box()) }.size)
    }

    @Test
    fun linesThatGoOnInEachOtherBecomeOne() {
        assertEquals(listOf(line(0, 0, 300, 0)), tidied(wire(100, 0, 200, 0), wire(0, 0, 100, 0), wire(300, 0, 150, 0)).lines)
        assertEquals(listOf(line(0, 0, 200, 100)), tidied(wire(0, 0, 100, 50), wire(200, 100, 80, 40)).lines)
        assertEquals(2, tidied(wire(0, 0, 100, 0), bus(100, 0, 200, 0)).lines.size)
        assertEquals(2, tidied(wire(0, 0, 100, 0), wire(100, 0, 200, 0).copy(stroke = Stroke(width = 5))).lines.size)
        assertEquals(2, tidied(wire(0, 0, 100, 0), wire(0, 10, 100, 10)).lines.size)
        assertEquals(3, tidied(wire(0, 0, 100, 0), wire(100, 0, 200, 0), wire(100, 0, 100, 50)).lines.size)
    }

    @Test
    fun whatSaysNothingGoes() {
        assertTrue(tidied(wire(5, 5, 5, 5), dot(0, 0)).items.isEmpty())
        assertEquals(1, tidied(wire(0, 0, 100, 0), wire(100, 0, 0, 0)).lines.size)
        val double = tidied(wire(0, 0, 100, 0), wire(0, 0, -100, 0), wire(0, 0, 0, 100), dot(0, 0), dot(0, 0))
        assertEquals(listOf(Point.ZERO), double.dots)
    }

    @Test
    fun onlyWhatIsNearAChangeIsTidied() {
        val file = sheetOf(listOf(wire(0, 0, 100, 0), wire(100, 0, 200, 0), wire(0, 5000, 100, 5000)))
        val edited = file.edited {
            add(wire(100, 5000, 200, 5000))
            tidy()
        }
        assertEquals(listOf(line(0, 0, 100, 0), line(0, 5000, 200, 5000), line(100, 0, 200, 0)), edited.lines)
    }

    @Test
    fun brokenLineStaysInItsGroup() {
        val wire = wire(0, 0, 100, 0)
        val file = sheetOf(listOf(wire, Group(Uuid.random(), "G", setOf(wire.id))))
        val broken = file.edited { breakLinesAt(Point(40, 0)) }
        val ids = broken.items.items.filterIsInstance<Line>().mapTo(HashSet()) { it.id }
        assertEquals(2, ids.size)
        assertEquals(ids, broken.items.items.filterIsInstance<Group>().single().members)
        val joined = broken.edited {
            touch(Point(40, 0))
            tidy()
        }
        assertEquals(
            setOf(joined.items.items.filterIsInstance<Line>().single().id),
            joined.items.items.filterIsInstance<Group>().single().members,
        )
    }

    @Test
    fun wireIsCutBetweenTwoPoints() {
        fun cut(wire: Line, a: Int, b: Int) = sheetOf(listOf(wire)).edited { cutWire(Point(a, 0), Point(b, 0)) }.lines
        assertEquals(listOf(line(0, 0, 30, 0), line(60, 0, 100, 0)), cut(wire(0, 0, 100, 0), 30, 60))
        assertEquals(listOf(line(0, 0, 30, 0), line(60, 0, 100, 0)), cut(wire(100, 0, 0, 0), 30, 60))
        assertEquals(listOf(line(60, 0, 100, 0)), cut(wire(0, 0, 100, 0), 0, 60))
        assertEquals(listOf(line(0, 0, 30, 0)), cut(wire(0, 0, 100, 0), 100, 30))
        assertEquals(listOf(line(0, 0, 100, 0)), cut(wire(0, 0, 100, 0), 0, 100))
        assertEquals(listOf(line(0, 0, 100, 0)), cut(wire(0, 0, 100, 0), 50, 150))
    }

    @Test
    fun entriesBreakTheirBus() {
        val file = sheetOf(
            listOf(bus(0, 0, 0, 1000), entry(0, 500), wire(-10, 200, 10, 200), dot(0, 200)),
        ).edited { breakLinesAtJoints() }
        assertEquals(5, file.lines.size)
    }

    @Test
    fun placesFollowAnEdit() {
        val file = sheetOf(List(200) { wire(0, it * 10, 5, it * 10) })
        val index = file.places
        val edited = file.edited { this[7] = (get(7) as Line).copy(end = Point(9999, 70)) }
        assertEquals(listOf(7), SheetDraft(edited, Uuid.NIL).near(Point(6000, 70)))
        assertTrue(SheetDraft(file, Uuid.NIL).near(Point(6000, 70)).isEmpty())
        assertSame(edited.places, edited.places)
        assertTrue(index !== edited.places)
    }

    @Test
    fun loadedSheetLacksNoJunctions() {
        val project = loadSchematicProject(
            "qa/data/eeschema/issue18346.kicad_sch",
        ) { path -> runCatching { kicadFile(path) }.getOrNull() }
        for (file in checkNotNull(project).schematic.files.values) {
            assertEquals(emptyList(), SheetDraft(file, Uuid.NIL).missingJunctions(file.items.handles.asList()))
        }
    }
}
