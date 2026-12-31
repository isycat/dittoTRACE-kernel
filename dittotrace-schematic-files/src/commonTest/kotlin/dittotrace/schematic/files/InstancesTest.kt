package dittotrace.schematic.files

import dittotrace.schematic.Label
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Symbol
import dittotrace.schematic.TextOwner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** What the symbols and the pins of a sheet are where the sheet is shown. */
class InstancesTest {
    private fun symbol(number: Int, reference: String, instances: String = "") = """
        (symbol (lib_id "Device:X") (at $number 0 0) (unit 1) (uuid "00000000-0000-0000-0000-00000000000$number")
            (property "Reference" "$reference" (at 0 0 0)) (property "Value" "v" (at 0 0 0)) $instances)
    """

    private fun instance(project: String, path: String, reference: String) =
        "(instances (project \"$project\" (path \"$path\" (reference \"$reference\") (unit 1))))"

    /** A sheet that was part of another project is opened by itself. */
    @Test
    fun sheetOpenedByItselfKeepsItsReferences() {
        val root = "10000000-0000-0000-0000-000000000000"
        val elsewhere = "/20000000-0000-0000-0000-000000000000/30000000-0000-0000-0000-000000000000"
        val symbols = listOf(
            symbol(1, "R?", instance("Parent", elsewhere, "R202")),
            symbol(2, "C101", instance("Alone", "/$root", "C101")),
            symbol(3, "L1"),
        )
        val text = """(kicad_sch (version 20260101) (generator "eeschema") (uuid "$root") (paper "A4") ${symbols.joinToString("")})"""
        val schematic = assertNotNull(loadSchematic("alone.kicad_sch") { text.encodeToByteArray() }).schematic
        val placed = PlacedSymbols(schematic)
        assertEquals(setOf("R202", "C101", "L1"), placed.all.map { placed.reference(it) }.toSet())
    }

    @Test
    fun formulasInSheetPinsAreWorkedOutInsideTheirSheet() {
        val schematic = kicadSchematic("issue24044/issue24044")
        val texts = texts(schematic)
        val below = schematic.hierarchy.places.filter { it.parent != null }
        assertEquals(2, below.size)
        for (place in below) {
            val first = (place.page.toInt() - 2) * 2
            val pins = assertNotNull(place.sheet).pins.map { texts.shown(it.content.text, TextOwner.OfSheetPin(place, it)) }
            assertEquals(setOf("Ch$first", "Ch${first + 1}"), pins.toSet())
            val labels = assertNotNull(schematic.fileAt(place)).items.items.filterIsInstance<Label>()
            assertEquals(pins.toSet(), labels.map { texts.shown(it.content.text, TextOwner.OfLabel(place, it)) }.toSet())
        }
    }

    @Test
    fun savedSymbolsNameTheProject() {
        val schematic = kicadSchematic("issue24044/issue24044")
        val saved = saveSchematic(schematic).values.map { readSchematicFile(it) }
        val instances = saved.flatMap { file -> file.sheet.items.items.filterIsInstance<Symbol>().flatMap { it.instances } }
        assertEquals(setOf("issue24044"), instances.map { it.project }.toSet())
    }
}
