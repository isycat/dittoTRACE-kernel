package dittotrace.schematic.files

import dittotrace.files.KicadFormat
import dittotrace.schematic.Drawing
import dittotrace.schematic.Group
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.Line
import dittotrace.testkit.SyntaxLists
import dittotrace.testkit.kicadFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Schematics and symbols as files of KiCad 10, against files that KiCad 10 itself wrote of the same ones. */
class OlderSheetTest {
    private fun golden(which: String, name: String) = kicadFile("qa/data/downgrade/golden/$which/$name")

    private fun assertSame(expected: ByteArray, actual: ByteArray) {
        val (gone, new) = SyntaxLists(expected).differences(SyntaxLists(actual))
        assertEquals(gone.joinToString("\n"), new.joinToString("\n"))
    }

    @Test
    fun filesAreAsKicad10WritesThem() {
        val sheet = readSchematicFile(golden("current", "body_styles.kicad_sch"))
        assertSame(golden("v10", "body_styles.kicad_sch"), writeSchematicFile(sheet, format = KicadFormat.KICAD_10))
        val symbols = readSymbolLibrary(golden("current", "metadata.kicad_sym")).symbols.values
        assertSame(golden("v10", "metadata.kicad_sym"), writeSymbolLibrary(symbols, KicadFormat.KICAD_10))
    }

    private fun sheet(content: String) = readSchematicFile(
        "(kicad_sch (version 20261130) (generator \"eeschema\") (uuid \"$ID\") (paper \"A4\") $content)".encodeToByteArray(),
    )

    private fun lossOf(content: String) = sheet(content).limitedTo(KicadFormat.KICAD_10).lost

    @Test
    fun whatKicad10DoesNotKnowIsTold() {
        assertEquals(emptySet(), lossOf("(junction (at 1 2) (uuid \"$A\"))"))
        assertEquals(setOf(SheetLoss.LOCKS), lossOf("(junction (at 1 2) (uuid \"$A\") (locked yes))"))
        assertEquals(setOf(SheetLoss.BUS_ZEROS), lossOf("(label \"D[01..10]\" (at 1 2 0) (uuid \"$A\"))"))
        assertEquals(setOf(SheetLoss.VARIABLES), lossOf("(text \"\${SYMBOL_IS_POWER}\" (at 1 2 0) (uuid \"$A\"))"))
    }

    @Test
    fun arrowsAreDrawnAndStayInTheirGroup() {
        val line = "(polyline (pts (xy 0 0) (xy 10 0)) (end_shape arrow) (uuid \"$A\"))"
        val older = sheet("$line (group \"g\" (uuid \"$B\") (members \"$A\"))").limitedTo(KicadFormat.KICAD_10)
        assertEquals(setOf(SheetLoss.LINE_ENDINGS), older.lost)
        val items = older.file.sheet.items.items
        assertEquals(1, items.count { it is Line })
        assertEquals(1, items.count { it is Drawing })
        assertEquals(items.filter { it !is Group }.map { it.id }.toSet(), items.filterIsInstance<Group>().single().members)
    }

    @Test
    fun pinsWithEscapedNumbersAreTakenApart() {
        val pin = """(pin passive line (at 0 0 0) (length 2.54) (name "A") (number "[1,A\\-2]"))"""
        val library = """(lib_symbols (symbol "l:s" (property "Reference" "U" (at 0 0 0)) (symbol "s_1_1" $pin)))"""
        val placed = """(symbol (lib_id "l:s") (at 0 0 0) (unit 1) (uuid "$A") (pin "[1,A\\-2]" (uuid "$B")))"""
        val older = sheet("$library $placed").limitedTo(KicadFormat.KICAD_10)
        assertEquals(setOf(SheetLoss.PIN_STACKS), older.lost)
        val numbers = older.file.sheet.symbols.getValue("l:s").items.filterIsInstance<LibraryPin>().map { it.number }
        assertEquals(listOf("1", "A-2"), numbers)
        val written = writeSchematicFile(older.file, format = KicadFormat.KICAD_10).decodeToString()
        assertTrue("(pin \"1\"" in written && "(pin \"A-2\"" in written)
    }

    private companion object {
        const val ID = "00000000-0000-0000-0000-000000000001"
        const val A = "00000000-0000-0000-0000-00000000000a"
        const val B = "00000000-0000-0000-0000-00000000000b"
    }
}
