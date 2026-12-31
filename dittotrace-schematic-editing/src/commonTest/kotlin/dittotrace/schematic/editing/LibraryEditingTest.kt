package dittotrace.schematic.editing

import dittotrace.geometry.Point
import dittotrace.model.Command
import dittotrace.model.LibraryId
import dittotrace.model.Outcome
import dittotrace.schematic.BodyStyles
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.PinType
import dittotrace.schematic.files.readSymbolLibrary
import dittotrace.schematic.files.writeSymbolLibrary
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class LibraryEditingTest {
    private fun symbol(name: String, parent: String? = null, keywords: String = name) =
        LibrarySymbol(LibraryId("", name), parent = parent, keywords = keywords)

    private fun setOfSymbols(vararg symbols: LibrarySymbol) = SymbolSet(symbols.associateBy { it.name })

    private fun SymbolSet.after(command: Command<SymbolSet>) = assertIs<Outcome.Done<SymbolSet>>(command.applyTo(this)).design

    private fun SymbolSet.parents() = symbols.values.associate { it.name to it.parent }

    private val family = setOfSymbols(symbol("Base"), symbol("Child", "Base"), symbol("Grandchild", "Child"), symbol("Other"))

    @Test
    fun symbolGoesWithThoseMadeFromIt() {
        assertEquals(setOf("Child", "Grandchild"), family.madeFrom(setOf("Base")))
        assertEquals(setOf("Other"), family.after(RemoveSymbols(setOf("Base"))).symbols.keys)
        assertEquals(setOf("Base", "Child", "Other"), family.after(RemoveSymbols(setOf("Grandchild"))).symbols.keys)
        assertIs<Outcome.Refused>(RemoveSymbols(setOf("None")).applyTo(family))
    }

    @Test
    fun renamedSymbolKeepsThoseMadeFromIt() {
        val renamed = family.after(PutSymbol(symbol("New"), replacing = "Base"))
        assertEquals(mapOf("New" to null, "Child" to "New", "Grandchild" to "Child", "Other" to null), renamed.parents())
        assertEquals(renamed.parents(), family.after(RenameSymbols(mapOf("Base" to "New"))).parents())
        val written = readSymbolLibrary(writeSymbolLibrary(renamed.symbols.values))
        assertEquals(renamed.parents(), written.symbols.mapValues { it.value.parent })
    }

    @Test
    fun namesCanBeSwapped() {
        val swapped = family.after(RenameSymbols(mapOf("Base" to "Other", "Other" to "Base")))
        assertEquals("Other", swapped.symbols.getValue("Child").parent)
        assertEquals("Base", swapped.symbols.getValue("Other").keywords)
        assertEquals("Other", swapped.symbols.getValue("Base").keywords)
    }

    @Test
    fun wrongLibrariesAreRefused() {
        val wrong = listOf(
            PutSymbol(symbol("Base")),
            PutSymbol(symbol("Other"), replacing = "Base"),
            PutSymbol(symbol("New"), replacing = "None"),
            PutSymbol(symbol("New", "None")),
            PutSymbol(symbol("Base", "Grandchild"), replacing = "Base"),
            PutSymbol(symbol("")),
            PutSymbol(symbol("A:B")),
            RenameSymbols(mapOf("Base" to "Other")),
            RenameSymbols(mapOf("None" to "New")),
        )
        for (command in wrong) assertIs<Outcome.Refused>(command.applyTo(family), "$command")
        assertEquals("Base", family.after(PutSymbol(symbol("Sibling", "Base"))).symbols.getValue("Sibling").parent)
        assertNull(family.whole("Grandchild")?.parent)
    }

    private fun pin(number: String, x: Int = 0, type: PinType = PinType.PASSIVE, unit: Int = 1, bodyStyle: Int = 1) =
        LibraryPin(number, "P", type, at = Point(x, 0), unit = unit, bodyStyle = bodyStyle)

    private fun drawn(vararg pins: LibraryPin) = symbol("S").copy(items = pins.asList())

    private fun LibrarySymbol?.numbers() = this?.pins?.map { it.number }

    @Test
    fun newUnitsAndBodyStylesAreLikeTheFirst() {
        val dual = drawn(pin("1"), pin("2", unit = 0)).withUnits(2)
        assertEquals(listOf("1" to 1, "2" to 0, "1" to 2), dual.pins.map { it.number to it.unit })
        assertEquals(listOf("1", "2"), dual.withUnits(1).numbers())
        assertEquals(listOf("1", "2"), drawn(pin("1"), pin("2")).withUnits(3, likeFirst = false).numbers())
        val gate = drawn(pin("1"), pin("2", bodyStyle = 0)).withBodyStyles(BodyStyles.DeMorgan)
        assertEquals(listOf("1" to 1, "2" to 0, "1" to 2), gate.pins.map { it.number to it.bodyStyle })
        assertEquals(listOf("1", "2"), gate.withBodyStyles(BodyStyles.One).numbers())
    }

    @Test
    fun pinsAtOnePlaceBecomeOne() {
        val symbol = drawn(pin("3"), pin("1"), pin("9", x = 25400), pin("2"), pin("[7,8]"))
        assertEquals(listOf("[1-3]", "9", "[7,8]"), symbol.withPinsStacked(setOf(0, 1, 3)).numbers())
        assertEquals(listOf("[1-3,7,8]", "9"), symbol.withPinsStacked(setOf(0, 1, 3, 4)).numbers())
        assertNull(symbol.withPinsStacked(setOf(0, 2)))
        assertNull(symbol.withPinsStacked(setOf(0)))
        assertNull(symbol.withPinsStacked(setOf(0, 99)))
    }

    @Test
    fun stackedPinIsTakenApart() {
        val apart = checkNotNull(drawn(pin("[10,8,12]", type = PinType.POWER_INPUT)).withPinUnstacked(0))
        assertEquals(listOf("8", "10", "12"), apart.numbers())
        assertEquals(listOf(true, false, false), apart.pins.map { it.isVisible })
        assertEquals(listOf(PinType.POWER_INPUT, PinType.PASSIVE, PinType.PASSIVE), apart.pins.map { it.type })
        assertEquals("[8,10,12]", apart.withPinsStacked(setOf(0, 1, 2)).numbers()?.single())
        val input = checkNotNull(drawn(pin("[1-2]", type = PinType.INPUT)).withPinUnstacked(0))
        assertEquals(listOf(PinType.INPUT), input.pins.map { it.type }.distinct())
        assertNull(drawn(pin("1")).withPinUnstacked(0))
        assertNull(drawn(pin("[1")).withPinUnstacked(0))
    }

    @Test
    fun pinsOfOtherUnitsAreChangedAlike() {
        val quad = drawn(pin("1"), pin("2", x = 25400)).withUnits(4)
        val named = quad.withPinInAllUnits(0, quad.pins[0].copy(name = "SYNCED", nameSize = 25400))
        assertEquals(quad.items.size, named.items.size)
        assertEquals(List(4) { "SYNCED" to 25400 }, named.pins.filter { it.at.x == 0 }.map { it.name to it.nameSize })
        assertEquals(listOf("P"), named.pins.filter { it.at.x != 0 }.map { it.name }.distinct())
        val common = quad.withPinInAllUnits(0, quad.pins[0].copy(unit = 0))
        assertEquals(listOf(0), common.pins.filter { it.at.x == 0 }.map { it.unit })
        assertEquals(quad.items.size - 3, common.items.size)
    }
}
