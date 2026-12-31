package dittotrace.schematic.editing

import dittotrace.geometry.Point
import dittotrace.model.Command
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.schematic.Attributes
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Schematic
import dittotrace.schematic.Symbol
import dittotrace.schematic.mapItems
import dittotrace.schematic.named
import dittotrace.schematic.ownAttributes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame

class UnitSyncingTest {
    private val path = "qa/data/eeschema/issue12814_1.kicad_sch"
    private val design by lazy { AddVariant("V1").on(twoParts()) }
    private val top by lazy { design.hierarchy.places.first() }

    private fun Command<Schematic>.on(schematic: Schematic) = assertIs<Outcome.Done<Schematic>>(applyTo(schematic)).design

    private fun Schematic.units(reference: String): List<PlacedSymbol> = PlacedSymbols(this).let { symbols ->
        symbols.all.filter { symbols.reference(it, withUnit = false) == reference }.sortedBy { it.unit }
    }

    private fun handleOf(schematic: Schematic, id: Uuid) =
        schematic.files.getValue(path).items.let { items -> items.handles.first { items[it].id == id } }

    private val first by lazy { design.units("U2").first() }

    private fun changed(change: (Symbol) -> Symbol): Schematic =
        ChangeItems(path, mapOf(handleOf(design, first.symbol.id) to change(first.symbol)), Uuid.NIL).on(design)

    private fun Schematic.synced(variant: String = "", shared: Set<SharedByUnits> = SharedByUnits.entries.toSet()) =
        SyncUnits(top.path, first.symbol.id, variant, shared).on(this)

    private fun Schematic.values(variant: String = "", name: String = "Value") = PlacedSymbols(this, variant).let { symbols ->
        units("U2").map { unit -> unit.symbol.fields.named(name)?.let { symbols.text(unit, it) } }.distinct()
    }

    private fun Symbol.with(field: Field) = copy(fields = fields.filter { it.name != field.name } + field)

    private val maker by lazy {
        checkNotNull(
            first.symbol.field(FieldKind.VALUE),
        ).copy(kind = FieldKind.USER, name = "Maker", at = first.symbol.at + Point(0, 12700))
            .withText("ACME")
    }

    @Test
    fun unitsGetValuesFieldsAndAttributes() {
        val value = checkNotNull(first.symbol.field(FieldKind.VALUE)).withText("BBB")
        val synced = changed { it.with(maker).with(value).copy(attributes = Attributes(isNotFitted = true)) }.synced()
        assertEquals(listOf<String?>("BBB"), synced.values())
        assertEquals(listOf<String?>("ACME"), synced.values(name = "Maker"))
        val units = synced.units("U2").map { it.symbol }
        assertEquals(listOf(true), units.map { it.attributes.isNotFitted }.distinct())
        for (unit in units) assertEquals(Point(0, 12700), checkNotNull(unit.fields.named("Maker")).at - unit.at)
        assertEquals(design.units("U1").map { it.symbol }, synced.units("U1").map { it.symbol })
        assertSame(synced, synced.synced())
        val without = ChangeItems(path, mapOf(handleOf(synced, first.symbol.id) to first.symbol), Uuid.NIL).on(synced).synced()
        assertEquals(listOf<String?>(null), without.values(name = "Maker"))
    }

    @Test
    fun onlyWhatIsAskedForIsShared() {
        val value = checkNotNull(first.symbol.field(FieldKind.VALUE)).withText("BBB")
        val changed = changed { it.with(maker).with(value) }
        assertEquals(listOf(null), changed.synced(shared = setOf(SharedByUnits.VALUE)).values(name = "Maker").drop(1))
        assertEquals(2, changed.synced(shared = setOf(SharedByUnits.FIELDS)).values().size)
    }

    @Test
    fun variantIsSyncedWithoutTheDesign() {
        val before = design.values()
        val marked = changed { it.with(maker) }.synced()
        val symbol = marked.units("U2").first().symbol
        val content = symbol.variant(top.path, "V1")
            .copy(
                attributes = Attributes(isNotFitted = true, isExcludedFromParts = true),
                fields = mapOf("Value" to "AAA", "Maker" to "222"),
            )
        val synced = ChangeVariant(path, handleOf(marked, symbol.id), top.path, "V1", content, Uuid.NIL).on(marked).synced("V1")
        assertEquals(listOf<String?>("AAA"), synced.values("V1"))
        assertEquals(listOf<String?>("222"), synced.values("V1", "Maker"))
        assertEquals(before, synced.values())
        assertEquals(listOf<String?>("ACME"), synced.values(name = "Maker"))
        val variant = PlacedSymbols(synced, "V1")
        assertEquals(listOf(content.attributes), synced.units("U2").map(variant::ownAttributes).distinct())
        assertEquals(listOf(Attributes.NONE), synced.units("U2").map { it.symbol.attributes }.distinct())
        assertNull(synced.units("U1").first().symbol.instances.first().variants["V1"])
    }

    @Test
    fun pinsOfOneNumberAreUsedAlike() {
        val shared = first.symbol.pins.first()
        val synced = changed { it.copy(pins = it.pins.map { pin -> pin.copy(alternate = "ALT") }) }.synced()
        val pins = synced.units("U2").flatMap { it.symbol.pins }.filter { it.number == shared.number }
        assertEquals(listOf("ALT"), pins.map { it.alternate }.distinct())
        assertEquals(pins.size, pins.map { it.id }.distinct().size)
    }

    @Test
    fun unitsOfOtherPartsAreNotPlacedUnits() {
        fun missing(schematic: Schematic, id: Uuid) = PlacedSymbols(schematic).let { all ->
            all.unplacedUnits(
                all.all.first {
                    it.symbol.id ==
                        id
                },
            )
        }

        fun Schematic.without(id: Uuid) = DeleteItems(path, setOf(handleOf(this, id)), Uuid.NIL).on(this)
        assertEquals(emptyList(), missing(design, first.symbol.id))
        val second = design.units("U2")[1]
        assertEquals(listOf(second.unit), missing(design.without(second.symbol.id), first.symbol.id))
        assertEquals(emptyList(), missing(design.without(second.symbol.id), design.units("U1").first().symbol.id))

        val source = first.symbol.source.copy(name = "OTHER")
        val new = design.files.getValue(path).mapItems { item ->
            if (item !is Symbol) return@mapItems item
            val isOther = item.id == first.symbol.id
            item.copy(
                source = if (isOther) source else item.source,
                localName = if (isOther) item.libraryName else item.localName,
                instances = item.instances.map { it.copy(reference = "U?") },
            )
        }
        val open = design.withFile(path, new)
        assertEquals((1..7).toList() - first.unit, missing(open, first.symbol.id))
        assertEquals(emptyList(), missing(open, second.symbol.id))
    }
}
