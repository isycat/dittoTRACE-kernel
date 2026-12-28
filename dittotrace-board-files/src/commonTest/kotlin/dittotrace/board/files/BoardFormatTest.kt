package dittotrace.board.files

import dittotrace.board.DrillSymbols
import dittotrace.board.Footprint
import dittotrace.board.Group
import dittotrace.board.Tolerance
import dittotrace.board.Via
import dittotrace.files.KicadFormat
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.testkit.SyntaxLists
import dittotrace.testkit.kicadFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Boards as files of KiCad 10, against files that KiCad 10 itself wrote of the same boards. */
class BoardFormatTest {
    private fun golden(which: String, name: String) = kicadFile("qa/data/downgrade/golden/$which/$name.kicad_pcb")

    @Test
    fun boardsAreAsKicad10WritesThem() {
        for (name in listOf("geometry", "graphics", "metadata", "modern_metadata")) {
            val written = writeBoard(readBoard(golden("current", name)).value, KicadFormat.KICAD_10)
            val (gone, new) = SyntaxLists(golden("v10", name)).differences(SyntaxLists(written))
            assertEquals("", gone.joinToString("\n"), name)
            // KiCad leaves charts of drills out. Here they are tables like any other.
            assertEquals(if (name == "modern_metadata") listOf("(table") else emptyList(), new.map { it.lines()[0] }, name)
        }
    }

    private fun lossOf(content: String) = readBoard(
        "(kicad_pcb (version 20261217) (generator \"pcbnew\") $content)".encodeToByteArray(),
    ).value.limitedTo(KicadFormat.KICAD_10).lost

    @Test
    fun boardsOnlySayTheyAreNewerWhereTheyAre() {
        fun versionOf(symbols: DrillSymbols): String {
            val empty = readBoard("(kicad_pcb (version 20261217) (generator \"pcbnew\"))".encodeToByteArray()).value
            val written = writeBoard(empty.copy(setup = empty.setup.copy(drillSymbols = symbols))).decodeToString()
            return written.substringAfter("(version ").substringBefore(')')
        }
        // The first release candidate of KiCad 11 refuses all that says it is newer.
        assertEquals("20261031", versionOf(DrillSymbols()))
        assertEquals("20261217", versionOf(DrillSymbols(platedTolerance = Tolerance(50_000, 0))))
    }

    @Test
    fun whatKicad10DoesNotKnowIsTold() {
        assertEquals(emptySet(), lossOf(""))
        val text = """(gr_text "${'$'}{R1:PROPERTY.Maker}" (at 0 0) (layer "F.SilkS") (effects (font (size 1 1))))"""
        assertEquals(setOf(FormatLoss.VARIABLES), lossOf(text))
        val scaled = """(footprint "a:b" (layer "F.Cu") (transform (translate 1 2) (rotate 30) (scale 2 2))
            (pad "1" smd rect (at 1 0 30) (size 1 2) (layers "F.Cu")))"""
        assertEquals(setOf(FormatLoss.SCALES), lossOf(scaled))
    }

    @Test
    fun whatIsScaledIsAsLargeInKicad10() {
        val scaled = """(kicad_pcb (version 20261217) (generator "pcbnew") (footprint "a:b" (layer "F.Cu")
            (transform (translate 1 2) (rotate 0) (scale 2 3)) (pad "1" smd rect (at 1 1 0) (size 1 2) (layers "F.Cu"))))"""
        val written = writeBoard(readBoard(scaled.encodeToByteArray()).value, KicadFormat.KICAD_10)
        val pad = readBoard(written).value.all<Footprint>().single().pads.single()
        assertEquals(Point(2 * MM, 3 * MM), pad.at)
        assertEquals(Point(2 * MM, 6 * MM), pad.stack.shape(Layer.FRONT_COPPER).size)
    }

    @Test
    fun whatARuleMadeStaysWithoutTheRule() {
        val board = readBoard(kicadFile("qa/data/downgrade/regressions/via_generators/via_generators.kicad_pcb")).value
        val older = board.limitedTo(KicadFormat.KICAD_10)
        assertTrue(FormatLoss.GENERATORS in older.lost)
        assertEquals(board.all<Via>().size, older.board.all<Via>().size)
        val known = older.board.handles.keys
        assertTrue(older.board.all<Group>().all { group -> known.containsAll(group.members) })
    }
}
