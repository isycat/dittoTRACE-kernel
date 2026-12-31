package dittotrace.schematic.files

import dittotrace.geometry.Point
import dittotrace.model.LibraryId
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.schematic.BusAlias
import dittotrace.schematic.Group
import dittotrace.schematic.Junction
import dittotrace.schematic.Line
import dittotrace.schematic.PinMapChoice
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetFile
import dittotrace.schematic.Symbol
import dittotrace.schematic.TopSheet
import dittotrace.schematic.filesOfOthers
import dittotrace.schematic.pinsOf
import dittotrace.testkit.kicadFile
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** What a schematic has after it is read, or saved and read again. */
class LoadedSheetsTest {
    private inline fun <reified T : SchematicItem> Schematic.all(): List<T> = files.values.flatMap { it.items.items }.filterIsInstance<T>()

    private fun saveAndLoad(file: SheetFile): SheetFile {
        val schematic = Schematic(mapOf(FILE to file), listOf(TopSheet(file.id, FILE, "Root", "1")))
        return reload(saveSchematic(schematic), schematic).schematic.files.getValue(FILE)
    }

    private fun block(at: Point): List<SchematicItem> {
        val wire = Line(Uuid.random(), Line.Kind.WIRE, at, at + Point(100000, 0))
        val dot = Junction(Uuid.random(), wire.end)
        return listOf(wire, dot, Group(Uuid.random(), "Block", setOf(wire.id, dot.id), LibraryId("Lib", "Block")))
    }

    @Test
    fun loadSchGroups() {
        val group = kicadSchematic("groups_load_save").all<Group>().single()
        assertEquals("GroupName", group.name)
        assertEquals(2, group.members.size)
    }

    @Test
    fun groupsOfDesignBlocksStayApart() {
        val items = block(Point.ZERO) + block(Point(500000, 0))
        val loaded = saveAndLoad(SheetFile(Uuid.random(), items = Table.of(items)))
        assertEquals(items.filterIsInstance<Group>().toSet(), loaded.items.items.filterIsInstance<Group>().toSet())
    }

    @Test
    fun itemsOfOneIdGetTheirOwn() {
        val (wire, dot) = block(Point.ZERO)
        val copy = (wire as Line).copy(start = Point(0, 50000), end = Point(100000, 50000))
        val loaded = saveAndLoad(SheetFile(Uuid.random(), items = Table.of(listOf(wire, dot, copy)))).items.items.toList()
        assertEquals(3, loaded.map { it.id }.toSet().size)
        assertEquals(setOf(wire.start, copy.start), loaded.filterIsInstance<Line>().map { it.start }.toSet())
        assertTrue(loaded.any { it is Line && it.id == wire.id })
    }

    @Test
    fun loadsSheetWithUnnamedPin() {
        val pins = kicadSchematic("issue25469/issue25469").files.getValue("$DATA/issue25469/issue25469.kicad_sch")
            .items.items.filterIsInstance<Sheet>().flatMap { it.pins }.toList()
        assertEquals(3, pins.size)
        assertEquals(1, pins.count { it.name.isEmpty() })
    }

    @Test
    fun issue25583EquidistantPinsStayDistinct() {
        val file = kicadSchematic("issue25583/issue25583").files.values.first()
        val places = file.items.items.filterIsInstance<Symbol>().flatMap { symbol ->
            file.pinsOf(symbol).filter { it.number == "1" }.map { symbol.placed(it.at) }
        }
        assertEquals(2, places.toSet().size)
    }

    @Test
    fun sharedSubSheetScreenReuse() {
        val loaded = checkNotNull(
            loadSchematic(
                listOf(TopSheetFile("$DATA/issue23403/issue23403.kicad_sch"), TopSheetFile("$DATA/issue23403/top_level_sheet_1.kicad_sch")),
                kicadSchematic("issue23403/issue23403").settings,
            ) { path -> runCatching { kicadFile(path) }.getOrNull() },
        ).schematic
        assertEquals(setOf(0, 1), loaded.showing("shared1.kicad_sch").map { loaded.tops.indexOf(it.top) }.toSet())
    }

    @Test
    fun filesSharedByProjectsAreKnown() {
        val folder = "schematic_object_tests"
        val alone = kicadSchematic("$folder/not_shared_by_multiple_projects/not_shared_by_multiple_projects")
        assertEquals(emptySet(), alone.filesOfOthers())
        assertNotEquals(emptySet(), kicadSchematic("$folder/shared_by_multiple_projects/project_a/project_a").filesOfOthers())
    }

    @Test
    fun sheetsOfOneFileAreCounted() {
        fun mostShown(name: String) = kicadSchematic(name).let { all -> all.files.keys.maxOf { all.hierarchy.showing(it).size } }
        assertEquals(1, mostShown("netlists/group_bus_matching/group_bus_matching"))
        assertTrue(mostShown("netlists/complex_hierarchy/complex_hierarchy") > 1)
    }

    @Test
    fun cancelInASubsheetStopsTheWholeLoad() {
        val path = "$DATA/netlists/hierarchy_aliases/hierarchy_aliases.kicad_sch"
        assertFailsWith<CancellationException> {
            loadSchematicProject(path) {
                if (it.endsWith("kicad_sch") && it != path) throw CancellationException("Enough")
                runCatching { kicadFile(it) }.getOrNull()
            }
        }
    }

    @Test
    fun namesOfBusAliasesHaveNoSpacesAround() {
        val text = "(kicad_sch (version 20260101) (generator \"test\") (uuid \"${Uuid.random()}\")" +
            " (bus_alias \"  BUS1 \" (members \" NET1\" \"NET2  \" \"\" \"   \" \" A B \")))"
        assertEquals(listOf(BusAlias("BUS1", listOf("NET1", "NET2", "A B"))), readSchematicFile(text.encodeToByteArray()).sheet.busAliases)
    }

    @Test
    fun baseOverrideRoundTripThroughFile() {
        val symbol = Symbol(Uuid.random(), LibraryId("L", "LM358"), at = Point.ZERO)
        val choice = PinMapChoice(PinMapChoice.Mode.NAMED_MAP, "DFN-8-EP", mapOf("1" to "8"))
        val file = SheetFile(Uuid.random(), items = Table.of(listOf(symbol.copy(pinMap = choice))))
        assertEquals(choice, saveAndLoad(file).items.items.filterIsInstance<Symbol>().single().pinMap)
        val plain = file.copy(items = Table.of(listOf(symbol)))
        val saved = saveSchematic(Schematic(mapOf(FILE to plain), listOf(TopSheet(plain.id, FILE)))).getValue(FILE).decodeToString()
        assertFalse("pin_map_override" in saved)
    }

    private companion object {
        const val FILE = "main.kicad_sch"
    }
}
