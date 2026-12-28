package dittotrace.schematic.format

import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.schematic.Attributes
import dittotrace.schematic.Line
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.SchematicSettings
import dittotrace.schematic.Sheet
import dittotrace.schematic.Symbol
import dittotrace.schematic.TopSheet
import dittotrace.schematic.Variant
import dittotrace.schematic.files.loadSchematicProject
import dittotrace.schematic.mapItems
import dittotrace.testkit.kicadFile
import dittotrace.yaml.YamlError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SheetFileTest {
    private fun schematic(name: String = "complex_hierarchy"): Schematic =
        checkNotNull(loadSchematicProject("$name.kicad_sch") { runCatching { kicadFile("demos/$name/$it") }.getOrNull() }).schematic

    private fun Schematic.all(): List<SchematicItem> = files.values.flatMap { it.items.items }

    @Test
    fun aSheetThatIsShownTwiceKeepsWhatItsSymbolsAreAtEachPlace() {
        val before = schematic()
        val after = saved(before)
        fun references(schematic: Schematic) =
            PlacedSymbols(schematic).all.map { it.place.path.toString() + " " + it.baseReference }.sorted()
        assertTrue(before.hierarchy.showing("ampli_ht.kicad_sch").size == 2)
        assertEquals(references(before), references(after))
        assertEquals(before.hierarchy.places.map { it.page }, after.hierarchy.places.map { it.page })
    }

    @Test
    fun variantsOfOnePlaceStayThere() {
        val plain = schematic()
        val places = plain.hierarchy.showing("ampli_ht.kicad_sch").map { it.path }
        val unfitted = mapOf("Cheap" to Variant(Attributes(isNotFitted = true), mapOf("Value" to "none")))
        fun with(paths: List<UuidPath>): Schematic {
            val sheet = plain.files.getValue("ampli_ht.kicad_sch").mapItems { item ->
                if (item !is Symbol) return@mapItems item
                item.copy(instances = item.instances.map { if (it.path in paths) it.copy(variants = unfitted) else it })
            }
            return plain.withFile("ampli_ht.kicad_sch", sheet)
        }
        for (paths in listOf(places, places.take(1), places.drop(1))) {
            val symbols = saved(with(paths)).all().filterIsInstance<Symbol>().filter { it.instances.size == 2 }
            assertTrue(symbols.isNotEmpty())
            for (symbol in symbols) {
                assertEquals(
                    paths.toSet(),
                    symbol.instances.filter {
                        it.variants == unfitted
                    }.mapTo(HashSet()) { it.path },
                )
            }
        }
    }

    @Test
    fun whatIsNamedKeepsItsId() {
        val before = schematic("video")
        val wire = before.all().filterIsInstance<Line>().first { it.kind == Line.Kind.WIRE }
        val pin = before.all().filterIsInstance<Sheet>().flatMap { it.pins }.first()
        val named = setOf(wire.id, pin.id)
        val shelves = SheetShelves().updated(before)
        val after = readSheetFiles(sheetFiles(before, shelves, named), before.tops, before.settings, shelves.readAgain()).schematic
        assertEquals(wire, after.all().find { it.id == wire.id }.let { (it as Line).copy(start = wire.start, end = wire.end) })
        assertTrue(after.all().filterIsInstance<Sheet>().any { sheet -> sheet.pins.any { it.id == pin.id && it.name == pin.name } })
        assertEquals(1, after.all().count { it.id == wire.id })
    }

    private fun read(text: String): Schematic {
        val head = "format: dittotrace\nversion: 1\nkind: sheet\nid: ${Uuid.NIL}\n"
        val tops = listOf(TopSheet(Uuid.NIL, "main.dittotrace"))
        return readSheetFiles(
            mapOf("main.dittotrace" to (head + text).encodeToByteArray()),
            tops,
            SchematicSettings(),
            SheetShelves(),
        ).schematic
    }

    @Test
    fun mistakesAreToldWithTheirLine() {
        assertEquals(Table.of(emptyList<SchematicItem>()).size, read("").all().size)
        assertEquals(6, assertFailsWith<YamlError> { read("wires:\n  - 1,2 3\n") }.line)
        assertEquals(5, assertFailsWith<YamlError> { read("wire:\n  - 1,2 3,4\n") }.line)
        assertEquals(6, assertFailsWith<YamlError> { read("drawings:\n  - squiggle 1,2 3,4\n") }.line)
        val missing =
            assertFailsWith<YamlError> {
                read("symbols:\n  - symbol: R1\n    id: ${Uuid.NIL}\n    from: a:b\n    symbol file: r\n    at: 1,2\n")
            }
        assertTrue("There is no symbol file 'r'" in missing.message.orEmpty())
    }
}
