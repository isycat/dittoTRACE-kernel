package dittotrace.schematic.editing

import dittotrace.geometry.Point
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.schematic.Group
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Schematic
import dittotrace.schematic.Sheet
import dittotrace.schematic.Symbol
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PastingTest {
    private val by = Point(2_540_000, 0)

    private fun Schematic.paste(
        path: String,
        fragment: Fragment,
        numbers: PastedNumbers = PastedNumbers.UNIQUE,
        seed: Uuid = Uuid.NIL,
    ): Schematic = assertIs<Outcome.Done<Schematic>>(PasteItems(path, fragment, by, seed, numbers).applyTo(this)).design

    private fun Schematic.references(): List<String> = PlacedSymbols(this).let { symbols -> symbols.all.map { symbols.reference(it) } }

    private fun Schematic.symbols(path: String) = files.getValue(path).items.items.filterIsInstance<Symbol>()

    private val gates by lazy { kicadSchematic("issue12814_1") }
    private val gatesPath = "qa/data/eeschema/issue12814_1.kicad_sch"

    private fun all(schematic: Schematic, path: String) = schematic.files.getValue(path).items.handles.toSet()

    @Test
    fun pastedPartsGetNumbersOfTheirOwn() {
        val fragment = gates.copied(gates.hierarchy.places.first(), all(gates, gatesPath))
        val pasted = gates.paste(gatesPath, fragment)
        val references = pasted.references()
        assertEquals(references.size, references.distinct().size)
        assertEquals(2 * gates.references().size, references.size)
        assertTrue(gates.references().all { it in references })
        val units = pasted.symbols(gatesPath).filter { it.fields.first().text == "U2" }
        assertEquals((1..7).toList(), units.map { it.unit }.sorted())
        fun parts(references: List<String>) = references.filter { '#' !in it }.sorted()
        assertEquals(
            parts(gates.references() + gates.references()),
            parts(gates.paste(gatesPath, fragment, PastedNumbers.KEEP).references()),
        )
        assertTrue(gates.paste(gatesPath, fragment, PastedNumbers.REMOVE).references().any { it.startsWith("U?") })
    }

    @Test
    fun pastedItemsAreNewAndBelongToTheirSheetAlone() {
        val fragment = gates.copied(gates.hierarchy.places.first(), all(gates, gatesPath))
        val pasted = gates.paste(gatesPath, fragment)
        val items = pasted.files.getValue(gatesPath).items.items
        assertEquals(items.size, items.map { it.id }.distinct().size)
        val pins = pasted.symbols(gatesPath).flatMap { symbol -> symbol.pins.map { it.id } }
        assertEquals(pins.size, pins.distinct().size)
        val paths = pasted.hierarchy.showing(gatesPath).map { it.path }
        val old = gates.symbols(gatesPath).map { it.id }
        for (symbol in pasted.symbols(gatesPath)) if (symbol.id !in old) assertEquals(paths, symbol.instances.map { it.path })
        assertEquals(items, gates.paste(gatesPath, fragment).files.getValue(gatesPath).items.items)
        assertNotEquals(items, gates.paste(gatesPath, fragment, seed = Uuid.random()).files.getValue(gatesPath).items.items)
    }

    /** A copy of a library symbol that differs from the one of that name on the sheet goes by another. */
    @Test
    fun pastedSymbolsKeepTheNumbersOfTheirPins() {
        val name = "74xx:74LS04"
        fun LibrarySymbol.renumbered() = copy(items = items.map { if (it is LibraryPin) it.copy(number = "A${it.number}") else it })
        val fragment = gates.copied(gates.hierarchy.places.first(), all(gates, gatesPath))
        val other = fragment.copy(symbols = fragment.symbols.mapValues { (_, symbol) -> symbol.renumbered() })
        fun Schematic.pins(library: String): Set<String> = files.getValue(gatesPath).let { file ->
            symbols(gatesPath).filter { it.libraryName == library }
                .flatMap { file.librarySymbol(it)?.pins.orEmpty() }.map { it.number }.toSet()
        }
        val before = gates.pins(name)
        val pasted = gates.paste(gatesPath, other)
        assertEquals(before, pasted.pins(name))
        assertEquals(before.map { "A$it" }.toSet(), pasted.pins("74LS04_1"))
    }

    @Test
    fun copiedLibrarySymbolStaysAsItWas() {
        val fragment = gates.copied(gates.hierarchy.places.first(), all(gates, gatesPath))
        val name = "74xx:74LS04"
        val other = fragment.copy(symbols = fragment.symbols.mapValues { (_, symbol) -> symbol.copy(keywords = "other") })
        val pasted = gates.paste(gatesPath, other)
        val file = pasted.files.getValue(gatesPath)
        val (old, new) = pasted.symbols(gatesPath).filter { it.source.toString() == name }.partition { it.libraryName == name }
        assertEquals(old.size, new.size)
        assertEquals(setOf("74LS04_1"), new.map { it.libraryName }.toSet())
        assertEquals("other", file.symbols.getValue("74LS04_1").keywords)
        assertEquals(gates.files.getValue(gatesPath).symbols.getValue(name), file.symbols[name])
        assertEquals(file.symbols, pasted.paste(gatesPath, other, seed = Uuid.random()).files.getValue(gatesPath).symbols)
        val bare = gates.paste(gatesPath, fragment.copy(symbols = emptyMap()))
        assertEquals(gates.files.getValue(gatesPath).symbols, bare.files.getValue(gatesPath).symbols)
    }

    @Test
    fun pastedSheetShowsTheSameFileWithOtherNumbers() {
        val start = kicadSchematic("issue20173/issue20173")
        val top = start.hierarchy.downward.first()
        val file = start.fileAt(top)!!
        val handle = file.items.handles.first { file.items[it] is Sheet }
        val sheet = file.items[handle] as Sheet
        val pasted = start.paste(top.file!!, start.copied(top, setOf(handle)))
        val added = pasted.hierarchy.places.filter { start.hierarchy[it.path] == null }
        val source = start.hierarchy.places.filter { it.path.startsWith(top.path + sheet.id) }
        assertEquals(source.map { it.file }.toSet(), added.map { it.file }.toSet())
        assertEquals(source.size, added.size)
        assertEquals(pasted.hierarchy.places.size, pasted.hierarchy.places.map { it.page }.distinct().size)
        assertNotEquals(sheet.name, added.first { it.path.steps.size == top.path.steps.size + 1 }.name)
        val before = PlacedSymbols(start)
        val after = PlacedSymbols(pasted)
        val old = after.all.filter { start.hierarchy[it.place.path] != null }
        assertEquals(before.all.map { before.reference(it) }, old.map { after.reference(it) })
        val references = after.all.groupBy { after.drawn(it)?.isPower }.values.flatMap { all -> all.map { after.reference(it) } }
        assertEquals(references.size, references.distinct().size)
        assertTrue(after.all.all { it.instance != null })
    }

    @Test
    fun sheetIsNotPastedIntoItself() {
        val start = kicadSchematic("issue20173/issue20173")
        val top = start.hierarchy.downward.first()
        val file = start.fileAt(top)!!
        val handle = file.items.handles.first { file.items[it] is Sheet }
        val inside = start.hierarchy[top.path + file.items[handle].id]!!
        assertIs<Outcome.Refused>(PasteItems(inside.file!!, start.copied(top, setOf(handle)), by, Uuid.NIL).applyTo(start))
    }

    /** A sheet pasted into another design brings its file along. */
    @Test
    fun filesComeAlong() {
        val start = kicadSchematic("issue20173/issue20173")
        val top = start.hierarchy.downward.first()
        val file = start.fileAt(top)!!
        val handle = file.items.handles.first { file.items[it] is Sheet }
        val pasted = gates.paste(gatesPath, start.copied(top, setOf(handle)))
        assertTrue(pasted.files.size > gates.files.size)
        val added = pasted.hierarchy.places.drop(1)
        assertTrue(added.isNotEmpty() && added.all { it.file in pasted.files })
        for (place in added) {
            val paths = pasted.hierarchy.showing(place.file!!).map { it.path }.toSet()
            assertTrue(pasted.symbols(place.file!!).all { symbol -> symbol.instances.map { it.path }.toSet() == paths })
        }
    }

    @Test
    fun namesAreFree() {
        assertEquals("A", freeName("A", emptySet()))
        assertEquals("A1", freeName("A", setOf("a")))
        assertEquals("A4", freeName("A2", setOf("A2", "A3")))
        assertEquals("", freeName("", setOf("A")))
    }

    @Test
    fun copiedGroupHasTheCopiesOfItsMembers() {
        val parts = gates.files.getValue(gatesPath).items.let { items -> items.handles.filter { items[it] is Symbol }.take(3).toSet() }
        val start = assertIs<Outcome.Done<Schematic>>(
            GroupItems(gatesPath, parts, Uuid.random(), "G").applyTo(gates),
        ).design
        val group = start.files.getValue(gatesPath).items.let { items -> items.handles.first { items[it] is Group } }
        val pasted = start.paste(gatesPath, start.copied(start.hierarchy.places.first(), setOf(group)))
        val items = pasted.files.getValue(gatesPath).items.items
        val (first, second) = items.filterIsInstance<Group>()
        assertEquals(listOf("G", "G1"), listOf(first.name, second.name))
        assertEquals(3, second.members.size)
        assertTrue(second.members.all { id -> items.any { it.id == id } && id !in first.members })
    }
}
