package dittotrace.schematic.editing

import dittotrace.model.LibraryId
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.schematic.Attributes
import dittotrace.schematic.FieldKind
import dittotrace.schematic.FieldUpdate
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.PinAlternate
import dittotrace.schematic.PinShape
import dittotrace.schematic.PinType
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Schematic
import dittotrace.schematic.Symbol
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SymbolUpdatesTest {
    private val path = "qa/data/eeschema/issue12814_1.kicad_sch"
    private val design by lazy { twoParts() }

    private fun Schematic.units(reference: String): List<PlacedSymbol> = PlacedSymbols(this).let { symbols ->
        symbols.all.filter { symbols.reference(it, withUnit = false) == reference }.sortedBy { it.unit }
    }

    private fun handles(reference: String): Set<Int> {
        val ids = design.units(reference).map { it.symbol.id }
        val items = design.files.getValue(path).items
        return items.handles.filterTo(HashSet()) { items[it].id in ids }
    }

    private val part by lazy { design.units("U2").first().symbol }
    private val library by lazy { checkNotNull(design.files.getValue(path).librarySymbol(part)) }

    private fun updated(to: LibrarySymbol, handles: Set<Int> = handles("U2"), update: SymbolUpdate = SymbolUpdate()): Schematic =
        assertIs<Outcome.Done<Schematic>>(command(to, handles, update).applyTo(design)).design

    private fun command(to: LibrarySymbol, handles: Set<Int> = handles("U2"), update: SymbolUpdate = SymbolUpdate()) =
        UpdateSymbols(mapOf(path to handles.associateWith { to }), Uuid.NIL, update)

    private fun LibrarySymbol.with(kind: FieldKind, text: String) =
        copy(fields = fields.map { if (it.kind == kind) it.withText(text) else it })

    @Test
    fun symbolsAreDrawnFromTheNewOne() {
        val new = library.copy(keywords = "new", attributes = Attributes(isExcludedFromParts = true)).with(FieldKind.VALUE, "New")
        val after = updated(new)
        val units = after.units("U2").map { it.symbol }
        assertEquals(design.units("U2").map { it.symbol.id }, units.map { it.id })
        assertEquals(listOf("New"), units.map { it.field(FieldKind.VALUE)?.text }.distinct())
        assertTrue(units.all { it.attributes.isExcludedFromParts })
        val old = design.units("U2").map { unit -> unit.symbol.pins.map { it.id }.toSet() }
        assertEquals(old, units.map { unit -> unit.pins.map { it.id }.toSet() })
        val file = after.files.getValue(path)
        assertEquals(listOf("new"), units.map { file.librarySymbol(it)?.keywords }.distinct())
        assertEquals(design.units("U1").map { it.symbol }, after.units("U1").map { it.symbol })
    }

    /** Where all symbols of a name are updated, the new library symbol takes the name, and the old one goes. */
    @Test
    fun oldLibrarySymbolStaysWhileItIsUsed() {
        val file = design.files.getValue(path)
        val all = file.items.handles.filterTo(HashSet()) { (file.items[it] as? Symbol)?.source == part.source }
        val new = library.copy(keywords = "new")
        assertEquals(file.symbols.keys, updated(new, all).files.getValue(path).symbols.keys)
        assertEquals("new", updated(new, all).files.getValue(path).symbols.getValue(part.libraryName).keywords)
        val some = updated(new, setOf(all.min())).files.getValue(path)
        assertEquals(file.symbols.keys + "${library.name}_1", some.symbols.keys)
        assertEquals(library, some.symbols[part.libraryName])
    }

    @Test
    fun referencesGetTheLettersOfTheNewSymbol() {
        val after = updated(library.copy(id = LibraryId("Other", "Gate")).with(FieldKind.REFERENCE, "IC"))
        assertEquals(design.units("U2").map { it.unit }, after.units("IC2").map { it.unit })
        assertTrue(after.units("U2").isEmpty())
        val texts = FieldUpdate(names = setOf("Value"))
        val kept = updated(library.with(FieldKind.REFERENCE, "IC"), update = SymbolUpdate(texts))
        assertEquals(design.units("U2").size, kept.units("U2").size)
    }

    @Test
    fun symbolsThatDoNotFitAreRefused() {
        assertIs<Outcome.Refused>(command(library.copy(unitCount = 1)).applyTo(design))
        assertIs<Outcome.Refused>(command(library.copy(parent = "other")).applyTo(design))
        assertIs<Outcome.Refused>(command(library, setOf(-1)).applyTo(design))
    }

    /** A pin goes on being used as it was where the new symbol has such a use under another name. */
    @Test
    fun usesOfPinsAreFoundAgain() {
        fun with(vararg uses: PinAlternate) = library.copy(
            items = library.items.map { if (it is LibraryPin) it.copy(alternates = uses.associateBy { use -> use.name }) else it },
        )
        val clock = PinAlternate("CLK", PinType.INPUT, PinShape.CLOCK)
        val first = updated(with(clock))
        val items = first.files.getValue(path).items
        val used = handles("U2").associateWith { handle ->
            (items[handle] as Symbol).let { it.copy(pins = it.pins.map { pin -> pin.copy(alternate = "CLK") }) }
        }
        val before = assertIs<Outcome.Done<Schematic>>(ChangeItems(path, used, Uuid.NIL).applyTo(first)).design
        fun uses(to: LibrarySymbol, update: SymbolUpdate = SymbolUpdate()) =
            assertIs<Outcome.Done<Schematic>>(command(to, update = update).applyTo(before)).design
                .units("U2").flatMap { it.symbol.pins }.map { it.alternate }.distinct()
        assertEquals(listOf("CLK"), uses(with(clock)))
        assertEquals(listOf("TICK"), uses(with(PinAlternate("OUT", PinType.OUTPUT, PinShape.LINE), clock.copy(name = "TICK"))))
        assertEquals(listOf(""), uses(with()))
        assertEquals(listOf(""), uses(with(clock), SymbolUpdate(alternates = true)))
    }
}
