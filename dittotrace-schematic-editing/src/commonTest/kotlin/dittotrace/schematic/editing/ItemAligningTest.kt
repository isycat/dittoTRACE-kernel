package dittotrace.schematic.editing

import dittotrace.geometry.Point
import dittotrace.model.Command
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Label
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetPin
import dittotrace.schematic.SheetSide
import dittotrace.schematic.TopSheet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class ItemAligningTest {
    private fun designOf(vararg items: SchematicItem): Schematic = sheetOf(items.asList()).let { file ->
        Schematic(mapOf("a" to file), listOf(TopSheet(file.id, "a")))
    }

    private fun Schematic.after(command: Command<Schematic>) =
        assertIs<Outcome.Done<Schematic>>(command.applyTo(this)).design.files.getValue("a").items.items

    @Test
    fun itemsComeInLineWithTheFarthestOrTheChosenOne() {
        val design = designOf(part(0, 0, 50800, 50800), part(127000, 254000, 101600, 50800), part(63500, 508000, 50800, 50800))
        fun left(command: AlignItems) = design.after(command).filterIsInstance<Sheet>().map { it.at.x }
        fun align(alignment: Alignment, target: Int? = null) = AlignItems("a", setOf(0, 1, 2), alignment, Uuid.NIL, target)
        assertEquals(listOf(0, 0, 0), left(align(Alignment.LEFT)))
        assertEquals(listOf(127000, 127000, 127000), left(align(Alignment.LEFT, target = 1)))
        assertEquals(listOf(177800, 127000, 177800), left(align(Alignment.RIGHT)))
        assertEquals(listOf(0, 0, 0), design.after(align(Alignment.TOP)).map { (it as Sheet).at.y })
        val centers = left(align(Alignment.CENTER, target = 0))
        assertEquals(listOf(0, -25400, 0), centers)
    }

    @Test
    fun lockedItemsStayAndOthersComeToThem() {
        val design = designOf(part(0, 0, 50800, 50800), part(127000, 254000, 50800, 50800).copy(isLocked = true))
        val aligned = design.after(AlignItems("a", setOf(0, 1), Alignment.LEFT, Uuid.NIL)).map { (it as Sheet).at.x }
        assertEquals(listOf(127000, 127000), aligned)
    }

    @Test
    fun pinsOfASheetWithoutALabelInsideGo() {
        val name = Field(FieldKind.SHEET_FILE, "Sheetfile", styled("b"))
        val pins = listOf("IN", "out", "GONE").map { SheetPin(Uuid.random(), styled(it), Point(0, 0), SheetSide.LEFT) }
        val design = designOf(part(0, 0, 50800, 50800).copy(fields = listOf(name), pins = pins))
        val inside =
            sheetOf(listOf(label("IN", 0, 0, Label.Kind.HIERARCHICAL), label("OUT", 0, 0, Label.Kind.HIERARCHICAL), label("GONE", 0, 0)))
        val after = design.withFile("b", inside).after(RemoveUnusedPins("a", 0, Uuid.NIL)).single() as Sheet
        assertEquals(listOf("IN", "out"), after.pins.map { it.content.text })
    }
}
