package dittotrace.schematic.files

import dittotrace.files.embeddedFile
import dittotrace.files.with
import dittotrace.model.EmbeddedFiles
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.schematic.BodyStyles
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.PinNumberDisplay
import dittotrace.schematic.PinType
import dittotrace.schematic.Schematic
import dittotrace.schematic.SheetFile
import dittotrace.schematic.TopSheet
import dittotrace.schematic.whole
import dittotrace.testkit.kicadFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What a library says of its symbols besides how they are drawn. */
class SymbolContentTest {
    private fun read(inside: String) =
        readSymbolLibrary("(kicad_symbol_lib (version 20260101) (generator \"test\") (symbol \"S\" $inside))".encodeToByteArray())

    private fun saved(vararg symbols: LibrarySymbol) = writeSymbolLibrary(symbols.asList()).decodeToString()

    private fun saveAndLoad(vararg symbols: LibrarySymbol) = readSymbolLibrary(saved(*symbols).encodeToByteArray()).symbols

    @Test
    fun wellFormedJumperPinGroupsAreParsed() {
        val expected = mapOf(
            "" to emptyList(),
            "()" to emptyList(),
            "(\"\")" to emptyList(),
            "(\"1\")" to listOf(setOf("1")),
            "(\"1\" \"2\" \"3\")" to listOf(setOf("1", "2", "3")),
            "(\"1\") (\"2\") (\"3\")" to listOf(setOf("1"), setOf("2"), setOf("3")),
            "(\"1\" \"2\") (\"3\" \"4\")" to listOf(setOf("1", "2"), setOf("3", "4")),
        )
        for ((text, groups) in expected) {
            val library = read("(jumper_pin_groups $text)")
            assertTrue(library.isWhole, text)
            assertEquals(groups, library.symbols.getValue("S").joinedPins, text)
        }
    }

    @Test
    fun malformedJumperPinGroupsAreRejected() {
        val wrong = listOf("\"\"", "\"A\"", "42", "42.42", "(42)", "(42.42)", "(42 42)", "((42 42))", "(bad_keyword 42)")
        for (text in wrong) assertFalse(read("(jumper_pin_groups $text)").isWhole, text)
    }

    @Test
    fun displayModeSurvivesTheFileFormat() {
        for (mode in PinNumberDisplay.entries) {
            val pin = LibraryPin("[1-4]", "A", PinType.PASSIVE, numberDisplay = mode, unit = 1, bodyStyle = 1)
            val back = saveAndLoad(LibrarySymbol(LibraryId("", "S"), items = listOf(pin))).getValue("S")
            assertEquals(mode, back.pins.single().numberDisplay)
        }
    }

    @Test
    fun filtersOfFootprintsAreWrittenWhereTheyAreOwn() {
        val root = LibrarySymbol(LibraryId("", "Root"), footprintFilters = listOf("SOIC*"))
        val heir = LibrarySymbol(LibraryId("", "Heir"), parent = "Root")
        val own = LibrarySymbol(LibraryId("", "Own"), parent = "Root", footprintFilters = listOf("DIP*", "QFN*"))
        val back = saveAndLoad(root, heir, own)
        assertEquals(listOf("SOIC*"), back.getValue("Root").footprintFilters)
        assertEquals(emptyList(), back.getValue("Heir").footprintFilters)
        assertEquals(listOf("DIP*", "QFN*"), back.getValue("Own").footprintFilters)
        assertEquals(listOf("SOIC*"), back.getValue("Heir").whole { back[it] }?.footprintFilters)
    }

    @Test
    fun bodyStylesSurviveRoundTrip() {
        val named = BodyStyles.Named(listOf("Wide", "Narrow"))
        val root = LibrarySymbol(LibraryId("", "Root"), unitCount = 2, unitNames = mapOf(2 to "Power"), bodyStyles = named)
        val back = saveAndLoad(root, LibrarySymbol(LibraryId("", "Heir"), parent = "Root"))
        val heir = checkNotNull(back.getValue("Heir").whole { back[it] })
        assertEquals(named, heir.bodyStyles)
        assertEquals(mapOf(2 to "Power"), heir.unitNames)
    }

    @Test
    fun orphanedBodyStyleItemsAreNotLoaded() {
        val gate = readSymbolLibrary(kicadFile("$DATA/libs/4xxx.kicad_sym")).symbols.getValue("4001")
        assertTrue(gate.items.any { it.bodyStyle > 1 })
        val back = saveAndLoad(gate.copy(bodyStyles = BodyStyles.One)).getValue("4001")
        assertEquals(BodyStyles.One, back.bodyStyles)
        assertTrue(back.items.none { it.bodyStyle > 1 })
        assertTrue(back.items(1, 1).isNotEmpty())
        assertEquals(gate.unitCount, back.unitCount)
    }

    @Test
    fun derivedSymbolEmbeddedFiles() {
        fun files(name: String) = EmbeddedFiles.NONE.with(embeddedFile(name, name.encodeToByteArray()))
        val parent = LibrarySymbol(LibraryId("", "Parent"), files = files("parent.pdf"))
        val plain = LibrarySymbol(LibraryId("", "Plain"), parent = "Parent")
        val own = LibrarySymbol(LibraryId("", "Own"), parent = "Parent", files = files("own.pdf"))
        val back = saveAndLoad(parent, plain, own)
        assertEquals(setOf("parent.pdf"), back.getValue("Parent").files.files.keys)
        assertEquals(emptySet(), back.getValue("Plain").files.files.keys)
        assertEquals(setOf("own.pdf"), back.getValue("Own").files.files.keys)
        val whole = checkNotNull(back.getValue("Own").whole(back::get))
        assertEquals(setOf("parent.pdf", "own.pdf"), whole.files.files.keys)

        val id = LibraryId("L", "Own")
        val sheet = SheetFile(Uuid.random(), symbols = mapOf("$id" to whole.copy(id = id)))
        val schematic = Schematic(mapOf("main.kicad_sch" to sheet), listOf(TopSheet(sheet.id, "main.kicad_sch")))
        val placed = reload(saveSchematic(schematic), schematic).schematic.files.values.single().symbols.getValue("$id")
        assertEquals(whole.files, placed.files)
    }
}
