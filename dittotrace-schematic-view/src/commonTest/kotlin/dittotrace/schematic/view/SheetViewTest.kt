package dittotrace.schematic.view

import dittotrace.drawing.box
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.schematic.DrawingStyle
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Junction
import dittotrace.schematic.Line
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.SchematicSettings
import dittotrace.schematic.SheetFile
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolOrientation
import dittotrace.schematic.TextBox
import dittotrace.schematic.TopSheet
import dittotrace.schematic.moved
import dittotrace.schematic.turned
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val WIDE = 25400

private fun schematicOf(vararg items: SchematicItem, style: DrawingStyle = DrawingStyle()): Schematic {
    val file = SheetFile(Uuid.random(), items = Table.of(items.asList()))
    return Schematic(mapOf("a" to file), listOf(TopSheet(Uuid.random(), "a", "a")), SchematicSettings(style = style))
}

private fun wire(x1: Int, y1: Int, x2: Int, y2: Int) = Line(Uuid.random(), Line.Kind.WIRE, Point(x1, y1), Point(x2, y2))

private fun Schematic.edited(change: Table.Editor<SchematicItem>.() -> Unit): Schematic {
    val (name, file) = files.entries.first()
    return withFile(name, file.copy(items = file.items.edited(change)))
}

private fun SheetView.symbol(reference: String): Int =
    file.items.handles.first { handle -> (file.items[handle] as? Symbol)?.field(FieldKind.REFERENCE)?.text == reference }

private val SheetView.boxes: Map<Int, Box> get() = file.items.handles.associateWith(::box)

class SheetViewTest {
    @Test
    fun itemsAreDrawnInTheirBoxes() {
        for (name in listOf("issue16538/issue16538", "variants/variants", "issue12814_1")) {
            val view = viewOf(kicadSchematic(name))
            for (handle in view.file.items.handles) {
                val box = view.box(handle).inflated(MIL)
                for (drawn in view.drawn(handle)) {
                    if (drawn !is Drawn.Shape) continue
                    val shape = drawn.graphic.box
                    assertTrue(
                        shape.origin in box && shape.end in box,
                        "$name: ${drawn.layer} of ${view.file.items[handle]::class.simpleName}",
                    )
                }
            }
        }
    }

    @Test
    fun viewFollowsTheSchematicByWhatChanged() {
        val first = kicadSchematic("issue12814_1")
        val view = viewOf(first)
        assertTrue(!view.extent.isEmpty)
        val worked = view.worked
        val moved = view.symbol("U1")
        val symbol = view.file.items[moved]
        val second = first.edited {
            set(moved, symbol.moved(Point(WIDE, WIDE)))
            remove(view.file.items.handles.first { it != moved })
            add(wire(0, 0, WIDE, 0))
        }
        view.update(second)
        assertTrue(view.worked > worked)
        assertTrue(view.worked - worked < worked / 4, "worked out ${view.worked - worked} boxes after $worked")
        assertEquals(viewOf(second).boxes, view.boxes)
        val far = Box(-WIDE, -WIDE, 2 * WIDE, WIDE)
        assertEquals(viewOf(second).near(far), view.near(far))
        view.update(first)
        assertEquals(viewOf(first).boxes, view.boxes)
    }

    @Test
    fun sheetThatIsGoneLeavesTheViewAsItWas() {
        val view = viewOf(schematicOf(wire(0, 0, WIDE, 0)))
        assertFalse(view.update(schematicOf(wire(0, 0, WIDE, 0))))
        assertEquals(1, view.near(Box(0, 0, 1, 1)).size)
    }

    @Test
    fun pointerFindsWhatIsUnderIt() {
        val view = viewOf(schematicOf(wire(0, 0, WIDE, 0), wire(WIDE, 0, 2 * WIDE, WIDE), Junction(Uuid.random(), Point(WIDE, 0))))
        val (first, slanted, dot) = view.file.items.handles.asList()
        assertEquals(listOf(first), view.hits(Point(WIDE / 2, 500)))
        assertEquals(emptyList(), view.hits(Point(WIDE / 2, 2000)))
        assertEquals(listOf(first), view.hits(Point(WIDE / 2, 2000), tolerance = 1500))
        assertEquals(listOf(first, slanted, dot), view.hits(Point(WIDE, 0)))
        assertEquals(emptyList(), view.hits(Point(2 * WIDE - 1000, 1000)))
        assertEquals(listOf(first, dot), view.hits(Box(-1, -5000, WIDE + 5000, 5000), whole = true))
        assertEquals(listOf(first, slanted, dot), view.hits(Box(WIDE - 5000, -5000, WIDE + 5000, 5000), whole = false))
    }

    @Test
    fun fieldsOfSymbolsArePickedByThemselves() {
        val view = viewOf(kicadSchematic("issue16538/issue16538"))
        val handle = view.symbol("C1")
        val texts = view.drawn(handle).filterIsInstance<Drawn.Text>().filter { it.layer == Layer.REFERENCE }
        assertEquals("C1", texts.single().text)
        assertEquals(listOf<Part>(Part.OfField(0)), view.partsAt(handle, texts.single().at))
        assertTrue(handle in view.hits(assertIs<Symbol>(view.file.items[handle]).at))
    }

    @Test
    fun wiresHopOverThoseThatAreSteeper() {
        val lying = wire(0, 0, 4 * WIDE, 0)
        val upright = wire(WIDE, -WIDE, WIDE, WIDE)
        val ending = wire(2 * WIDE, 0, 2 * WIDE, WIDE)
        val view = viewOf(schematicOf(lying, upright, ending, style = DrawingStyle(hopScale = 4.0)))
        val counts = view.file.items.handles.map { view.drawn(it).size }
        assertEquals(listOf(3, 1, 1), counts)
        val arc = view.drawn(0)[1] as Drawn.Shape
        val box = arc.graphic.figure.box()
        assertEquals(Point(WIDE, -6096), Point(box.center.x, box.origin.y))
        val straight = viewOf(schematicOf(lying, upright))
        assertEquals(1, straight.drawn(0).size)
    }

    @Test
    fun turningAnItemTurnsWhatIsDrawn() {
        val view = viewOf(kicadSchematic("issue16538/issue16538"))
        val handles = view.file.items.handles.filter { view.file.items[it] !is Symbol }
        for (by in SymbolOrientation.entries) {
            for (handle in handles) {
                val turned = view.schematic.edited { set(handle, view.file.items[handle].turned(by, Point.ZERO, DrawingStyle())) }
                val before = view.box(handle)
                val after = viewOf(turned).box(handle)
                val expected = Box.ofCorners(by.apply(before.origin), by.apply(before.end))
                if (view.file.items[handle] is TextBox) assertEquals(expected, after)
                assertTrue(abs(expected.width - after.width) <= 1 && abs(expected.height - after.height) <= 1)
            }
        }
    }

    @Test
    fun picturesCoverSheetsButNoWires() {
        val below = listOf(Layer.NOTE_BACKGROUND, Layer.SHEET_BACKGROUND, Layer.SYMBOL_BACKGROUND)
        assertEquals(below.toSet(), Layer.entries.filter { it < Layer.PICTURE }.toSet())
    }
}
