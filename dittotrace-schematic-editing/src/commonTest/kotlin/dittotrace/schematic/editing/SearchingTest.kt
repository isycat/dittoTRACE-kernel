package dittotrace.schematic.editing

import dittotrace.model.Command
import dittotrace.model.Outcome
import dittotrace.model.Table
import dittotrace.model.TextQuery
import dittotrace.model.Uuid
import dittotrace.schematic.Label
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.PinType
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.Schematic
import dittotrace.schematic.SheetFile
import dittotrace.schematic.Symbol
import dittotrace.schematic.TopSheet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SearchingTest {
    private val library = library("R").copy(items = listOf(LibraryPin("1", "SENSE", PinType.PASSIVE)))

    private val design: Schematic = Schematic(emptyMap(), listOf(TopSheet(Uuid.random(), "a"), TopSheet(Uuid.random(), "b"))).let { empty ->
        val (first, second) = empty.hierarchy.places
        fun file(vararg items: dittotrace.schematic.SchematicItem) =
            SheetFile(Uuid.random(), symbols = mapOf(library.id.toString() to library), items = Table.of(items.asList()))
        empty.withFiles(
            mapOf(
                "a" to file(symbol(library, first, "R1", "10k", 0), symbol(library, first, "R2", "10k", 100), label("SENSE_10k", 0, 0)),
                "b" to file(symbol(library, second, "R3", "10k", 0), symbol(library, second, "R4", "22k", 100)),
            ),
        )
    }

    private fun Schematic.after(command: Command<Schematic>) = assertIs<Outcome.Done<Schematic>>(command.applyTo(this)).design

    private fun Schematic.values() = files.values.flatMap { it.items.items }.filterIsInstance<Symbol>().map { it.fields[1].text }

    @Test
    fun textsAreFoundOnAllSheets() {
        val found = design.find(TextQuery("10k"))
        assertEquals(listOf("a", "a", "a", "b"), found.map { it.file })
        assertEquals(listOf(6..8), found.single { it.spot == TextSpot(TextSpot.Kind.TEXT) }.ranges)
        val second = design.hierarchy.places[1].path
        assertEquals(1, design.find(TextQuery("10k"), SearchScope(sheet = second)).size)
        assertEquals(3, design.find(TextQuery("10k"), SearchScope(fields = setOf("Value"))).size)
        assertEquals(1, design.find(TextQuery("10k"), SearchScope(items = setOf("a" to 1))).size)
        assertEquals(1, design.find(TextQuery("sense")).size)
        assertEquals(5, design.find(TextQuery("sense"), SearchScope(findsPins = true)).size)
    }

    @Test
    fun whatIsFoundIsReplaced() {
        val query = TextQuery("10k")
        val after = design.after(ReplaceTexts(query, "4k7", design.find(query, SearchScope(fields = setOf("Value")))))
        assertEquals(listOf("4k7", "4k7", "4k7", "22k"), after.values())
        val all = design.after(ReplaceTexts(query, "4k7", design.find(query)))
        assertTrue(all.files.getValue("a").items.items.any { it is Label && it.text == "SENSE_4k7" })
    }

    @Test
    fun referencesAreReplacedOnlyWhenAskedFor() {
        val query = TextQuery("R")
        val found = design.find(query, SearchScope(fields = setOf("Reference")))
        assertEquals(4, found.size)
        fun Schematic.references() = hierarchy.places.flatMap { place ->
            fileAt(place)?.items?.items.orEmpty().filterIsInstance<Symbol>().map { PlacedSymbol(place, it).baseReference }
        }
        assertEquals(design.references(), design.after(ReplaceTexts(query, "RX", found)).references())
        assertEquals(
            listOf("RX1", "RX2", "RX3", "RX4"),
            design.after(ReplaceTexts(query, "RX", found, replacesReferences = true)).references(),
        )
    }

    @Test
    fun everythingLikeTheChosenIsFound() {
        val chosen = ItemOnSheet(design.hierarchy.places[0].path, "a", 0)
        fun count(vararg traits: ItemTrait) = design.alike(chosen, traits.toSet()).size
        assertEquals(3, count(ItemTrait.VALUE))
        assertEquals(2, count(ItemTrait.VALUE, ItemTrait.SHEET))
        assertEquals(4, count(ItemTrait.LIBRARY_SYMBOL))
        assertEquals(4, count(ItemTrait.PREFIX))
        assertEquals(3, count(ItemTrait.SHEET))
        assertEquals(3, design.alike(chosen, emptySet(), setOf("Value")).size)
        assertEquals(listOf(chosen), design.alike(chosen, emptySet()))
    }
}
