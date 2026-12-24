package dittotrace.schematic.editing

import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.schematic.Group
import dittotrace.schematic.Numbering
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.PowerScope
import dittotrace.schematic.Schematic
import dittotrace.schematic.SheetFile
import dittotrace.schematic.TopSheet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class KicadNumberingTest {
    /** What a symbol is called before and after. Those that change are the chosen ones. */
    private class Case(val file: String, val start: Int, val name: String, vararg val symbols: Triple<String, String, String>)

    private val cases = listOf(
        Case(
            "test_multiunit_reannotate",
            1,
            "All units selected",
            Triple("cf058f25", "U99A", "U3A"),
            Triple("e6c8127f", "U99B", "U3B"),
            Triple("db066797", "U99C", "U3C"),
        ),
        Case(
            "test_multiunit_reannotate",
            1,
            "Only unit B selected",
            Triple("cf058f25", "U99A", "U99A"),
            Triple("e6c8127f", "U99B", "U2B"),
            Triple("db066797", "U99C", "U99C"),
        ),
        Case(
            "test_multiunit_reannotate",
            1,
            "Only units B and C selected",
            Triple("cf058f25", "U99A", "U99A"),
            Triple("e6c8127f", "U99B", "U3B"),
            Triple("db066797", "U99C", "U3C"),
        ),
        Case(
            "test_multiunit_reannotate_2",
            1,
            "All units selected",
            Triple("cf058f25", "U99A", "U3A"),
            Triple("e6c8127f", "U99B", "U3B"),
            Triple("db066797", "U99C", "U3C"),
        ),
        Case(
            "test_multiunit_reannotate_2",
            1,
            "Only unit B selected",
            Triple("cf058f25", "U99A", "U99A"),
            Triple("e6c8127f", "U99B", "U3B"),
            Triple("db066797", "U99C", "U99C"),
        ),
        Case(
            "test_multiunit_reannotate_2",
            1,
            "Only units B and C selected",
            Triple("cf058f25", "U99A", "U99A"),
            Triple("e6c8127f", "U99B", "U3B"),
            Triple("db066797", "U99C", "U3C"),
        ),
        Case(
            "test_multiunit_reannotate_3",
            1,
            "All units selected",
            Triple("cf058f25", "U99A", "U3A"),
            Triple("e6c8127f", "U99B", "U3B"),
            Triple("db066797", "U99C", "U3C"),
        ),
        Case(
            "test_multiunit_reannotate_3",
            1,
            "Only unit B selected",
            Triple("cf058f25", "U99A", "U99A"),
            Triple("e6c8127f", "U99B", "U3B"),
            Triple("db066797", "U99C", "U99C"),
        ),
        Case(
            "test_multiunit_reannotate_3",
            1,
            "Only units B and C selected",
            Triple("cf058f25", "U99A", "U99A"),
            Triple("e6c8127f", "U99B", "U3B"),
            Triple("db066797", "U99C", "U3C"),
        ),
        Case(
            "test_multiunit_reannotate_4",
            1,
            "Not previously annotated",
            Triple("549455c3", "U?B", "U2B"),
        ),
        Case(
            "test_multiunit_reannotate_5", 10, "Duplicate annotation. 1 selected",
            Triple("d43a1d25", "U2A", "U2A"),
            Triple("cd562bae", "U2B", "U2B"),
            Triple("3f20a749", "U2C", "U2C"),
            Triple("cf058f25", "U2A", "U2A"),
            Triple("e6c8127f", "U2B", "U11B"),
            Triple("db066797", "U2C", "U2C"),
        ),
        Case(
            "test_multiunit_reannotate_5", 10, "Duplicate annotation. 2 selected",
            Triple("d43a1d25", "U2A", "U2A"),
            Triple("cd562bae", "U2B", "U11B"),
            Triple("3f20a749", "U2C", "U2C"),
            Triple("cf058f25", "U2A", "U2A"),
            Triple("e6c8127f", "U2B", "U12B"),
            Triple("db066797", "U2C", "U2C"),
        ),
    )

    private fun Edited.named(start: String) = placed.first { it.symbol.id.toString().startsWith(start) }

    private fun Edited.fullReference(start: String) = PlacedSymbols(schematic).reference(named(start))

    @Test
    fun reannotate() {
        for (case in cases) {
            val edited = Edited("netlists/${case.file}/${case.file}")
            edited.setNumbering(Numbering(first = case.start))
            for ((id, before) in case.symbols) assertEquals(before, edited.fullReference(id), case.name)
            val chosen = case.symbols.filter { (_, before, after) -> before != after }.map { edited.named(it.first) }
            assertEquals(chosen.size, edited.number(chosen, OldNumbers.REPLACE).size)
            for ((id, _, after) in case.symbols) assertEquals(after, edited.fullReference(id), "${case.file}: ${case.name}")
        }
    }

    @Test
    fun reannotateDuplicates() {
        val edited = Edited("netlists/test_multiunit_reannotate_5/test_multiunit_reannotate_5")
        val chosen = listOf("cf058f25", "e6c8127f", "db066797")
        edited.number(chosen.map { edited.named(it) }, OldNumbers.MOVE)
        assertEquals(listOf("U3A", "U3B", "U3C"), chosen.map { edited.fullReference(it) })
        assertEquals(listOf("U2A", "U2B", "U2C"), listOf("d43a1d25", "cd562bae", "3f20a749").map { edited.fullReference(it) })
    }

    @Test
    fun reannotateSameValueMultiUnitPreservesGrouping() {
        val edited = Edited("netlists/test_multiunit_reannotate_same_value/test_multiunit_reannotate_same_value")
        edited.setNumbering(Numbering(first = 1))
        edited.number(old = OldNumbers.REPLACE)
        val parts = edited.placed.groupBy {
            it.symbol.id.toString().take(8)
        }.values.map { units -> units.map(edited::reference).distinct() }
        assertEquals(setOf(listOf("U2"), listOf("U3")), parts.toSet())
    }

    @Test
    fun unitsCanBeRegroupedAsTheyStand() {
        val edited = Edited("netlists/test_multiunit_reannotate_same_value/test_multiunit_reannotate_same_value")
        val done = edited.schematic.withNumbers(old = OldNumbers.REPLACE, regrouped = true) as NumberingResult.Done
        val units = PlacedSymbols(done.schematic).all.groupBy { it.baseReference }.mapValues { (_, all) -> all.map { it.unit }.sorted() }
        assertEquals(mapOf("U1" to listOf(1, 2, 3), "U2" to listOf(1, 2, 3)), units)
    }

    @Test
    fun aSymbolThatItsSheetHasNoDrawingOfKeepsItsReference() {
        val edited = Edited("netlists/test_multiunit_reannotate/test_multiunit_reannotate")
        val path = edited.root.file.orEmpty()
        edited.schematic = edited.schematic.withFile(path, edited.schematic.files.getValue(path).copy(symbols = emptyMap()))
        assertEquals(emptyList(), edited.number(old = OldNumbers.REPLACE))
    }

    @Test
    fun aReferenceOfDigitsStays() {
        val edited = Edited("issue13212")
        val id = edited.at(edited.root, "R1")
        edited.setBase(edited.root, id, "304")
        edited.number()
        assertEquals("304", edited.base(edited.root, id))
    }

    @Test
    fun issue23519GroupSelectionReannotatesPowerSymbols() {
        val power = library("PWR").copy(power = PowerScope.GLOBAL)
        val resistor = library("R")
        val file = SheetFile(Uuid.random(), symbols = listOf(power, resistor).associateBy { it.name })
        val edited = Edited(Schematic(mapOf("a" to file), listOf(TopSheet(Uuid.random(), "a"))))
        val symbols = listOf(
            symbol(power, edited.root, "#PWR01", "+3V3", -1000000),
            symbol(resistor, edited.root, "R123", "10k", 0),
            symbol(power, edited.root, "#PWR01", "+5V", 1000000),
        )
        val group = Group(Uuid.random(), "DesignBlock", symbols.drop(1).mapTo(HashSet()) { it.id })
        edited.schematic = edited.schematic.withFile("a", file.copy(items = Table.of(symbols + group)))
        val chosen = edited.placed.filter { it.symbol.id in group.members && it.baseReference.startsWith("#") }
        edited.number(chosen, OldNumbers.REPLACE)
        assertEquals(listOf("#PWR01", "R123", "#PWR02"), symbols.map { edited.reference(edited.root, it.id) })
    }

    @Test
    fun issue20173ClearAnnotationFieldCorruption() {
        val edited = Edited("issue20173/issue20173")
        val place = edited.schematic.hierarchy.places.first { it.parent != null }
        val before = edited.placed.filter { it.place.path == place.path && !it.baseReference.startsWith("#") }
        assertTrue(before.any { it.isNumbered })
        val sheet = checkNotNull(place.sheet).copy(id = Uuid.random(), instances = emptyList())
        val path = place.parent?.file.orEmpty()
        val parent = edited.schematic.files.getValue(path)
        edited.schematic = edited.schematic.withFile(path, parent.copy(items = parent.items.edited { add(sheet) }))
        val copy = edited.showing(place.file.orEmpty().substringAfterLast('/')).single { it.sheet?.id == sheet.id }
        edited.schematic = edited.schematic.withoutNumbers(edited.placed.filter { it.place.path == copy.path }).schematic
        for (it in before) {
            assertEquals(it.baseReference, edited.base(place, it.symbol.id))
            assertTrue(edited.base(copy, it.symbol.id).endsWith('?'))
        }
    }

    @Test
    fun numbersCanStartAtTheNumberOfTheSheet() {
        val edited = Edited("issue13212")
        edited.setNumbering(Numbering(start = Numbering.Start.SHEET_X_100))
        edited.number(old = OldNumbers.REPLACE)
        for (it in edited.placed) assertEquals(it.place.page.toInt(), it.baseReference.drop(1).toInt() / 100, it.baseReference)
        assertEquals(0, edited.duplicates())
    }

    @Test
    fun aNumberIsGivenAgainOnlyWhereThatIsWanted() {
        for ((reuses, expected) in listOf(true to "R1", false to "R9")) {
            val edited = Edited("issue13212")
            val id = edited.at(edited.root, "R1")
            edited.schematic = edited.schematic.withNumbering(edited.schematic.settings.numbering.copy(reuses = reuses))
            edited.schematic = edited.schematic.withoutNumbers().schematic
            assertNotEquals("R1", edited.base(edited.root, id))
            edited.number()
            assertEquals(expected, edited.placed.map { it.baseReference }.minBy { it.drop(1).toInt() })
        }
    }

    @Test
    fun manySymbolsAreNumberedInOnePass() {
        val resistor = library("R")
        val file = SheetFile(Uuid.random(), symbols = mapOf(resistor.name to resistor))
        val edited = Edited(Schematic(mapOf("a" to file), listOf(TopSheet(Uuid.random(), "a"))))
        val symbols = List(20_000) { symbol(resistor, edited.root, "R?", "10k", it) }
        edited.schematic = edited.schematic.withFile("a", file.copy(items = Table.of(symbols)))
        edited.number()
        assertEquals(List(symbols.size) { "R${it + 1}" }, edited.placed.map { it.baseReference })
    }
}
