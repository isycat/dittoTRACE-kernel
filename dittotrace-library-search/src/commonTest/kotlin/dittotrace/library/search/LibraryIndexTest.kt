package dittotrace.library.search

import dittotrace.board.files.readFootprint
import dittotrace.model.LibraryId
import dittotrace.schematic.files.readSymbolLibrary
import dittotrace.testkit.kicadFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LibraryIndexTest {
    private fun symbol(name: String, description: String = "", keywords: String = "", pins: Int = 2, filters: List<String> = emptyList()) =
        LibraryEntry(LibraryEntry.Kind.SYMBOL, LibraryId("Device", name), description, keywords, pins, null, filters)

    private fun footprint(name: String, pins: Int, description: String = "") =
        LibraryEntry(LibraryEntry.Kind.FOOTPRINT, LibraryId("Package", name), description, "", pins)

    private val index = LibraryIndex(
        listOf(
            symbol("R", "Resistor", "R res resistor", filters = listOf("R_*")),
            symbol("R_Network08", "8 resistor network, star topology", "R network star-topology", pins = 9),
            symbol(
                "LM358",
                "Low-Power, Dual Operational Amplifiers, DIP-8/SOIC-8",
                "dual opamp",
                pins = 8,
                filters = listOf("SOIC*3.9x4.9mm*"),
            ),
            symbol("AO3400A", "30V Vds, 5.8A Id, N-Channel MOSFET, SOT-23", "N-Channel MOSFET", pins = 3)
                .copy(footprint = LibraryId("Package", "SOT-23"), fields = mapOf("MPN" to "AO3400A-T7")),
            footprint("SOT-23", 3),
            footprint("SOT-23-5", 5),
            footprint("SOIC-8_3.9x4.9mm_P1.27mm", 8, "SOIC, 8 Pin"),
            footprint("SOIC-14_3.9x8.7mm_P1.27mm", 14, "SOIC, 14 Pin"),
            footprint("R_0603_1608Metric", 2, "Resistor SMD 0603"),
        ),
    )

    private fun names(text: String, vararg kinds: LibraryEntry.Kind) =
        index.search(text, kinds.toSet().ifEmpty { LibraryEntry.Kind.entries.toSet() }).map { it.entry.id.name }

    @Test
    fun theNameThatIsTypedComesFirst() {
        assertEquals("R", names("r").first())
        assertEquals(listOf("SOT-23", "SOT-23-5", "AO3400A"), names("sot-23"))
        assertEquals(listOf("SOT-23", "SOT-23-5"), names("sot23"))
    }

    @Test
    fun allWordsHaveToFit() {
        assertEquals(listOf("LM358"), names("opamp dual"))
        assertEquals(listOf("AO3400A"), names("mosfet 30v"))
        assertEquals(emptyList(), names("mosfet opamp"))
        assertEquals(listOf("AO3400A"), names("ao3400a-t7"))
    }

    @Test
    fun symbolsAndFootprintsAreFoundTogetherOrApart() {
        assertEquals(setOf("R", "R_Network08", "R_0603_1608Metric"), names("resistor").toSet())
        assertEquals(listOf("R_0603_1608Metric"), names("resistor", LibraryEntry.Kind.FOOTPRINT))
    }

    @Test
    fun patternsPinsAndLibrariesNarrowItDown() {
        assertEquals(listOf("SOIC-8_3.9x4.9mm_P1.27mm"), names("soic pins:8", LibraryEntry.Kind.FOOTPRINT))
        assertEquals(2, names("soic-*_p1.27mm").size)
        assertEquals(4, names("lib:device").size)
    }

    @Test
    fun whatIsFavouredComesFirst() {
        val used = index.search("", most = 1) { if (it.id.name == "LM358") 1 else 0 }
        assertEquals("LM358", used.single().entry.id.name)
        assertEquals(index.size, index.search("").size)
    }

    @Test
    fun footprintsThatSuitASymbol() {
        fun entry(name: String) = index.search(name).first().entry
        assertEquals(listOf("SOIC-8_3.9x4.9mm_P1.27mm"), index.footprintsFor(entry("LM358")).map { it.id.name })
        assertEquals(listOf("SOT-23"), index.footprintsFor(entry("AO3400A")).map { it.id.name })
        assertEquals(listOf("R_0603_1608Metric"), index.footprintsFor(entry("R")).map { it.id.name })
    }

    @Test
    fun entriesAreMadeFromLibraries() {
        val symbols = LibraryEntry.ofSymbols("4xxx", readSymbolLibrary(kicadFile("qa/data/eeschema/libs/4xxx.kicad_sym")).symbols)
        val gate = symbols.single { it.id.name == "4001" }
        assertEquals(14, gate.pins)
        assertTrue(gate.description.isNotEmpty() && gate.keywords.isNotEmpty())
        val part = kicadFile("qa/data/pcbnew/library_parity_zones.pretty/Abracon_PRO-OB-471.kicad_mod")
        assertEquals("Abracon_PRO-OB-471", LibraryEntry.of("RF", readFootprint(part).value).id.name)
        assertEquals("4001", LibraryIndex(symbols).search("4001").first().entry.id.name)
    }
}
