package dittotrace.schematic.files

import dittotrace.model.LibraryId
import dittotrace.schematic.AssociatedFootprint
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.PinMap
import dittotrace.syntax.SyntaxError
import dittotrace.testkit.kicadFile
import dittotrace.testkit.kicadText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val RESTORED = "qa/data/eeschema/reload_after_parse_error/ecc83-pp_restored.kicad_sym"

private fun library(count: Int) = buildString {
    append("(kicad_symbol_lib (version 20231120) (generator \"kicad_symbol_editor\")\n (generator_version \"8.0\")\n")
    for (i in 1..count) {
        append(
            """
            (symbol "Symbol_$i"
              (exclude_from_sim no) (in_bom yes) (on_board yes)
              (property "Reference" "U" (at 0 0 0) (effects (font (size 1.27 1.27))))
              (property "Value" "Symbol_$i" (at 0 2.54 0) (effects (font (size 1.27 1.27))))
              (property "Footprint" "" (at 0 0 0) (effects (font (size 1.27 1.27)) hide))
              (symbol "Symbol_${i}_1_1"
                (rectangle (start -2.54 2.54) (end 2.54 -2.54) (stroke (width 0.254) (type default)) (fill (type background)))
              )
            )
            """,
        )
    }
    append(")\n")
}

private fun read(text: String) = readSymbolLibrary(text.encodeToByteArray())

private fun written(symbol: LibrarySymbol) = writeSymbolLibrary(listOf(symbol)).decodeToString()

class SymbolLibraryFileTest {
    @Test
    fun validLibraryLoadsCompletely() {
        val read = read(library(5))
        assertEquals((1..5).map { "Symbol_$it" }, read.symbols.keys.toList())
        assertTrue(read.isWhole)
    }

    @Test
    fun parseErrorSkipsCorruptSymbol() {
        val read = read(library(5).replace("(symbol \"Symbol_3\"", "(symbol CORRUPT_DATA_HERE{{{invalid}}}syntax###\"Symbol_3\""))
        assertEquals(listOf(1, 2, 4, 5).map { "Symbol_$it" }, read.symbols.keys.toList())
        assertFalse(read.isWhole)
    }

    /** A symbol that is left out takes with it those that are made from it. */
    @Test
    fun symbolsWithoutTheirParentAreLeftOut() {
        val child = "(symbol \"Child\" (extends \"Symbol_3\") (property \"Reference\" \"U\" (at 0 0 0)))"
        val whole = library(3).dropLast(2) + child + ")"
        assertEquals("Symbol_3", read(whole).symbols.getValue("Child").parent)
        val broken = read(whole.replace("(symbol \"Symbol_3_1_1\"", "(symbol \"Other_1_1\""))
        assertEquals(setOf("Symbol_1", "Symbol_2"), broken.symbols.keys)
        assertEquals(2, broken.warnings.size)
    }

    @Test
    fun restoredLibraryReloadsAfterParseError() {
        val text = kicadText(RESTORED)
        val at = text.indexOf('\n', text.indexOf("(symbol \"R\"")) + 1
        assertFailsWith<SyntaxError> { read(text.substring(0, at) + "\t\t(garbage (((\n" + text.substring(at)) }
        assertTrue(read(text).symbols.keys.containsAll(listOf("R", "R_ALT", "R_US")))
    }

    @Test
    fun rootSymbolWithStackedAndSharedMaps() {
        val symbol = LibrarySymbol(
            LibraryId("", "LM358"),
            pinMaps = listOf(PinMap("STD-8", (1..8).associate { "$it" to "$it" }), PinMap("DFN-8-EP", mapOf("4" to "[4,9]"))),
            footprints = listOf(
                AssociatedFootprint(LibraryId("Package_SO", "SOIC-8"), "STD-8"),
                AssociatedFootprint(LibraryId("Package_DFN_QFN", "DFN-8-1EP"), "DFN-8-EP"),
                AssociatedFootprint(LibraryId("Package_SO", "VSSOP-8"), "STD-8"),
            ),
        )
        val read = read(written(symbol)).symbols.getValue("LM358")
        assertEquals(symbol.pinMaps, read.pinMaps)
        assertEquals(symbol.footprints, read.footprints)
    }

    @Test
    fun emptyStateProducesNoTokens() {
        val text = written(LibrarySymbol(LibraryId("", "Plain")))
        assertFalse("pin_maps" in text)
        assertFalse("associated_footprints" in text)
    }

    @Test
    fun derivedEmitsOnlyOwnSets() {
        val inheritor = LibrarySymbol(LibraryId("", "inheritor"), parent = "root")
        assertFalse("pin_maps" in written(inheritor))
        assertTrue("CHILD-MAP" in written(inheritor.copy(pinMaps = listOf(PinMap("CHILD-MAP", emptyMap())))))
    }

    @Test
    fun malformedInputIsRejected() {
        val bad = "(kicad_symbol_lib (version 20260101) (symbol \"Bad\" (pin_maps (pin_map \"M\" (entry \"1\")))))"
        assertFalse(read(bad).isWhole)
    }

    @Test
    fun newerFormatVersionIsRefused() {
        val newer = "(kicad_symbol_lib (version 99999999) (generator \"test\") (generator_version \"1\") (symbol \"A\"))"
        assertFailsWith<SyntaxError> { read(newer) }
    }

    /** KiCad wrote these files: they come out as they went in, but for the version. */
    @Test
    fun librariesAreWrittenAsKicadWritesThem() {
        assertSameFile(RESTORED) { writeSymbolLibrary(readSymbolLibrary(it).symbols.values) }
    }

    /** The version of KiCad that wrote this file did not yet put pins with properties of their own last. */
    @Test
    fun onlyPinsWithPropertiesMove() {
        val file = kicadFile("qa/data/downgrade/golden/current/metadata.kicad_sym")
        fun lines(bytes: ByteArray) = bytes.decodeToString().replace(HEADER, "").lines()
        val written = lines(writeSymbolLibrary(readSymbolLibrary(file).symbols.values))
        assertEquals(lines(file).sorted(), written.sorted())
        val pins = written.indexOfFirst { "CUSTOM_PIN_PROP" in it } to written.indexOfLast { "(pin passive" in it }
        assertTrue(pins.first > pins.second)
    }
}

private val HEADER = Regex("\\((version|generator|generator_version) [^)]*\\)")

internal fun assertSameFile(path: String, rewrite: (ByteArray) -> ByteArray) {
    val file = kicadFile(path)
    val rewritten = rewrite(file).decodeToString()
    assertEquals(file.decodeToString().replace(HEADER, ""), rewritten.replace(HEADER, ""), path)
}
