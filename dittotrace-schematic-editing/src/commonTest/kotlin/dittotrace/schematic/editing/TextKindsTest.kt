package dittotrace.schematic.editing

import dittotrace.geometry.Point
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Label
import dittotrace.schematic.Note
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Spin
import dittotrace.schematic.TextBox
import dittotrace.schematic.TopSheet
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class TextKindsTest {
    private val grid = Grid(Point(12700, 12700))

    private fun changed(item: SchematicItem, vararg kinds: TextKind): SchematicItem {
        val file = sheetOf(listOf(item))
        val design = Schematic(mapOf("a.kicad_sch" to file), listOf(TopSheet(file.id, "a.kicad_sch")))
        val handle = file.items.handles.single()
        val after = kinds.fold(design) { so, kind ->
            assertIs<Outcome.Done<Schematic>>(ChangeTextKind("a.kicad_sch", setOf(handle), kind, Uuid.NIL, grid).applyTo(so)).design
        }
        return after.files.getValue("a.kicad_sch").items[handle].also { assertEquals(item.id, it.id) }
    }

    private fun note(text: String) = Note(
        Uuid.random(),
        Spin.RIGHT.applyTo(styled(text).format).let {
            styled(text).copy(format = it)
        },
        Point(0, 0),
    )

    @Test
    fun namesOfNetsHaveNoSpaces() {
        assertEquals("My_net", assertIs<Label>(changed(note("My net"), TextKind.LOCAL)).text)
        assertEquals("A{slash}B", assertIs<Label>(changed(note("A/B"), TextKind.GLOBAL)).text)
        assertEquals("{A B}", assertIs<Label>(changed(note("{A B}"), TextKind.HIERARCHICAL)).text)
        assertEquals("A/B", assertIs<Note>(changed(note("A/B"), TextKind.GLOBAL, TextKind.NOTE)).content.text)
    }

    /** A local label lies along its wire, and the others stand at its end. */
    @Test
    fun labelsTurnWhereTheirWireIsOnTheOtherSide() {
        val local = label("A", 0, 0)
        assertEquals(Spin.RIGHT, local.spin)
        val global = assertIs<Label>(changed(local, TextKind.GLOBAL))
        assertEquals(Spin.LEFT, global.spin)
        assertEquals(Spin.LEFT, assertIs<Label>(changed(global, TextKind.HIERARCHICAL)).spin)
        assertEquals(Spin.RIGHT, assertIs<Label>(changed(global, TextKind.LOCAL)).spin)
    }

    @Test
    fun noteBecomesTheNetClassOfADirective() {
        val directive = assertIs<Label>(changed(note("Fast"), TextKind.DIRECTIVE))
        assertEquals("", directive.text)
        assertEquals(listOf(FieldKind.USER to "Fast"), directive.fields.map { it.kind to it.text })
    }

    @Test
    fun boxIsPutAroundItsTextAndTheTextComesOutAgain() {
        val box = assertIs<TextBox>(changed(note("Text"), TextKind.BOX))
        assertEquals("Text", box.box.content.text)
        assertTrue(box.box.margins.left == 9525 && box.box.box.width > 2 * 9525)
        val back = assertIs<Label>(changed(note("Text"), TextKind.BOX, TextKind.LOCAL))
        assertTrue(abs(back.at.x) <= 12700 && abs(back.at.y) <= 12700)
        assertEquals(back.at, grid.nearest(back.at))
    }
}
