package dittotrace.board.editing

import dittotrace.board.BoardText
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.FootprintVariant
import dittotrace.board.Group
import dittotrace.board.PartUnit
import dittotrace.board.TurnOver
import dittotrace.board.files.readBoard
import dittotrace.board.files.readFootprint
import dittotrace.board.flipped
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.testkit.kicadFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class FootprintExchangeTest {
    private fun footprint(value: String, extra: String = "", x: Int = 1, reference: String = "REF**") = readFootprint(
        """
        (footprint "Test:R" (version 20261217) (layer "F.Cu")
          (property "Reference" "$reference" (at 0 -2 0) (layer "F.SilkS") (effects (font (size 1 1) (thickness 0.15))))
          (property "Value" "$value" (at 0 2 0) (layer "F.Fab") (effects (font (size 1 1) (thickness 0.15))))
          (pad "1" smd rect (at -$x 0) (size 1 1) (layers "F.Cu" "F.Mask"))
          (pad "2" smd rect (at $x 0) (size 1 1) (layers "F.Cu" "F.Mask")) $extra)
        """.trimIndent().encodeToByteArray(),
    ).value

    private val placed = footprint("10k", reference = "R1").let { old ->
        old.copy(
            transform = old.transform.copy(offset = Point(5_000_000, 0)),
            pads = old.pads.mapIndexed { i, pad -> pad.copy(net = i + 1, pinName = "P$i", clearance = 300_000) },
            variants = mapOf("Prototype" to FootprintVariant(isNotFitted = true, fields = mapOf("MPN" to "RC0805FR-071KL"))),
            origin = old.origin.copy(units = listOf(PartUnit("A", listOf("1", "2")))),
            isLocked = true,
        )
    }

    @Test
    fun whatTiesAFootprintToTheDesignStays() {
        val new = placed.exchangedFor(footprint("R", x = 2), FootprintExchange(), copperLayers = 2)
        assertEquals(placed.id, new.id)
        assertEquals(placed.at, new.at)
        assertEquals(listOf("R1", "10k"), listOf(new.reference, new.value))
        assertEquals(placed.variants, new.variants)
        assertEquals(placed.origin, new.origin)
        assertTrue(new.isLocked)
        assertEquals(listOf(1, 2), new.pads.map { it.net })
        assertEquals(placed.pads.map { it.id to it.pinName }, new.pads.map { it.id to it.pinName })
        assertEquals(listOf(-2_000_000, 2_000_000), new.pads.map { it.at.x })
        assertEquals(listOf(null, null), new.pads.map { it.clearance })
        val kept = placed.exchangedFor(footprint("R"), FootprintExchange(takesOverrides = false), copperLayers = 2)
        assertEquals(listOf(300_000, 300_000), kept.pads.map { it.clearance })
    }

    @Test
    fun whatIsNewGetsItsOwnId() {
        val library =
            footprint(
                "R",
                """(pad "3" smd rect (at 0 3) (size 1 1) (layers "F.Cu")) (group "G" (uuid "00000000-0000-4000-8000-000000000001") (members))""",
            )
        val grouped = library.copy(groups = library.groups.map { it.copy(members = listOf(library.pads[2].id)) })
        val new = placed.exchangedFor(grouped, FootprintExchange(), copperLayers = 2)
        assertNotEquals(library.pads[2].id, new.pads[2].id)
        assertEquals(0, new.pads[2].net)
        assertEquals(listOf(new.pads[2].id), new.groups.single().members)
    }

    @Test
    fun textsAreKeptWhereTheyAreAskedFor() {
        val text = """(fp_text user "NOTE" (at 1 1 90) (layer "F.SilkS") (effects (font (size 2 2) (thickness 0.3))))"""
        val old = footprint("10k", text, reference = "R1")
        val library = footprint("R", text.replace("1 1 90", "3 3 0").replace("NOTE", "OTHER"))
        fun note(footprint: Footprint) = footprint.drawings.filterIsInstance<BoardText>().single()

        val taken = note(old.exchangedFor(library, FootprintExchange(), 2))
        assertEquals("OTHER" to Point(3_000_000, 3_000_000), taken.content.text to taken.at)
        val kept = note(old.exchangedFor(library, FootprintExchange(takesTexts = false, takesTextPlaces = false), 2))
        assertEquals(note(old).run { content to at }, kept.run { content to at })

        assertEquals(0, old.exchangedFor(footprint("R"), FootprintExchange(), 2).drawings.size)
        assertEquals("NOTE", note(old.exchangedFor(footprint("R"), FootprintExchange(dropsExtraTexts = false), 2)).content.text)
    }

    @Test
    fun aFootprintStaysOnItsSide() {
        val back = placed.flipped(placed.at, TurnOver(Flip.LEFT_RIGHT, 2))
        val new = back.exchangedFor(footprint("R"), FootprintExchange(alignsPads = true), copperLayers = 2)
        assertEquals(Layer.BACK_COPPER, new.layer)
        assertEquals(back.transform, new.transform)
        assertEquals(back.pads.map { it.at to it.layers }, new.pads.map { it.at to it.layers })
        assertEquals(back.field(FootprintField.VALUE)?.text?.layer, new.field(FootprintField.VALUE)?.text?.layer)
    }

    /** KiCad's issue 26111: an exchange must not take a footprint out of its group. */
    @Test
    fun aFootprintStaysInItsGroup() {
        val board = readBoard(kicadFile("qa/data/pcbnew/issue26111.kicad_pcb")).value
        val footprint = board.all<Footprint>().first()
        val new = footprint.exchangedFor(footprint, FootprintExchange(alignsPads = true), copperLayers = 2)
        val edited = board.edited { set(board.handles.getValue(footprint.id), new) }
        val group = edited.all<Group>().first()
        assertEquals(board.all<Group>().first(), group)
        assertTrue(group.members.all { it in edited.handles })
    }
}
