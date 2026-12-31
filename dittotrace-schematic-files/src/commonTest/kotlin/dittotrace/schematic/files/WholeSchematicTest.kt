package dittotrace.schematic.files

import dittotrace.drawing.Fill
import dittotrace.drawing.Paper
import dittotrace.files.Json
import dittotrace.geometry.Point
import dittotrace.model.Bytes
import dittotrace.model.EmbeddedFile
import dittotrace.model.EmbeddedFiles
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Hierarchy
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicSettings
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetFile
import dittotrace.schematic.TopSheet
import dittotrace.schematic.withPages
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WholeSchematicTest {
    private val sheet = Sheet(
        Uuid.random(),
        Point.ZERO,
        Point(1000, 1000),
        listOf(
            userField("Sheetname", "SubSheet", FieldKind.SHEET_NAME),
            userField("Sheetfile", "subsheet.kicad_sch", FieldKind.SHEET_FILE),
        ),
    )

    private fun twoSheets(
        sheet: Sheet,
        file: String = "subsheet.kicad_sch",
        settings: SchematicSettings = SchematicSettings(),
    ): Schematic {
        val top = SheetFile(Uuid.random(), Paper(Paper.Size.A4), items = Table.of(listOf(sheet)))
        val files = mapOf("main.kicad_sch" to top, file to SheetFile(Uuid.random()))
        return Schematic(files, listOf(TopSheet(top.id, "main.kicad_sch", "Root", "1")), settings)
    }

    private fun pages(schematic: Schematic) = schematic.hierarchy.places.map { it.page }

    @Test
    fun testSaveLoadHierarchicalSchematic() {
        val made = twoSheets(sheet)
        val saved = saveSchematic(made)
        val loaded = reload(saved, made)
        assertEquals(emptyList(), loaded.problems)
        assertEquals(listOf("1", "2"), pages(loaded.schematic))
        val again = saveSchematic(loaded.schematic)
        assertContentEquals(saved["subsheet.kicad_sch"], again["subsheet.kicad_sch"])
        assertTrue("(page \"2\")" in again.getValue("main.kicad_sch").decodeToString())
    }

    @Test
    fun testLoadLegacyHierarchicalSchematic() {
        val schematic = kicadSchematic("legacy_hierarchy/legacy_hierarchy")
        assertEquals(3, schematic.hierarchy.places.size)
        assertTrue(schematic.hierarchy.places.all { schematic.fileAt(it) != null })
        val symbols = PlacedSymbols(schematic).all
        assertTrue(symbols.isNotEmpty())
        for (it in symbols) assertEquals(it.place.path, assertNotNull(it.instance).path)
        val again = reload(saveSchematic(schematic), schematic).schematic
        assertEquals(symbols.map { it.baseReference }.sorted(), PlacedSymbols(again).all.map { it.baseReference }.sorted())
    }

    @Test
    fun testEmbeddedFilesPersistedInHierarchy() {
        val worksheet = EmbeddedFile("embed_wks.kicad_wks", EmbeddedFile.Kind.WORKSHEET, Bytes(byteArrayOf(1, 2, 3)), "00")
        val made = twoSheets(sheet).withEmbedded(EmbeddedFiles(mapOf(worksheet.name to worksheet)))
        val saved = saveSchematic(made).mapValues { it.value.decodeToString() }
        val top = saved.getValue("main.kicad_sch")
        for (part in listOf("embedded_files", worksheet.name, "(type worksheet)")) assertTrue(part in top, part)
        assertTrue("embedded_files" !in saved.getValue("subsheet.kicad_sch"))
    }

    @Test
    fun testLoadSheetFileWithTextVariable() {
        val name = "\${SUBSHEET_FILE}.kicad_sch"
        val settings = SchematicSettings(variables = mapOf("SUBSHEET_FILE" to "resolved_subsheet"))
        val named = sheet.copy(fields = sheet.fields.map { if (it.kind == FieldKind.SHEET_FILE) it.withText(name) else it })
        val made = twoSheets(named, "resolved_subsheet.kicad_sch", settings)
        val loaded = reload(saveSchematic(made), made)
        assertEquals(emptyList(), loaded.problems)
        val place = loaded.schematic.hierarchy.places.last()
        assertEquals("resolved_subsheet.kicad_sch", place.file)
        assertEquals(name, place.sheet?.fileName)
    }

    @Test
    fun missingFilesAndLoopsAreToldOf() {
        val made = twoSheets(sheet)
        val missing = checkNotNull(loadSchematic("main.kicad_sch") { path -> saveSheet(made, path).takeIf { path == "main.kicad_sch" } })
        assertEquals(listOf<FileProblem>(FileProblem.Missing("subsheet.kicad_sch")), missing.problems)
        assertEquals(2, missing.schematic.hierarchy.places.size)
        val broken = checkNotNull(
            loadSchematic("main.kicad_sch") { path ->
                if (path ==
                    "main.kicad_sch"
                ) {
                    saveSheet(made, path)
                } else {
                    "(kicad_sch".encodeToByteArray()
                }
            },
        )
        assertTrue(broken.problems.single() is FileProblem.Unreadable)
        assertNull(loadSchematic("nothing.kicad_sch") { null })
        val itself = twoSheets(
            sheet.copy(
                fields = sheet.fields.map {
                    if (it.kind ==
                        FieldKind.SHEET_FILE
                    ) {
                        it.withText("main.kicad_sch")
                    } else {
                        it
                    }
                },
            ),
        )
        val loop = reload(saveSchematic(itself), itself)
        assertEquals(listOf<FileProblem>(FileProblem.Loop("main.kicad_sch")), loop.problems)
    }

    @Test
    fun issue24360_RootSheetNameFallback() {
        val schematic = kicadSchematic("issue24360/issue24360")
        assertEquals("Root", schematic.hierarchy.places.single().name)
        assertEquals("Root", texts(schematic).shown("\${SHEETNAME}", schematic.hierarchy.places.single()))
    }

    @Test
    fun issue24360_RootSheetNameFromProject() =
        assertEquals("Custom Display Name", kicadSchematic("issue24360_project/issue24360_project").hierarchy.places.single().name)

    @Test
    fun sheetListGetOrdinalPath() {
        val hierarchy = kicadSchematic("netlists/complex_hierarchy/complex_hierarchy").hierarchy
        assertEquals(3, hierarchy.places.size)
        assertNull(hierarchy.first("nowhere"))
        assertEquals(hierarchy.places[0], hierarchy.first(checkNotNull(hierarchy.places[0].file)))
        assertEquals(hierarchy.places[1], hierarchy.first(checkNotNull(hierarchy.places[1].file)))
        assertEquals(hierarchy.places[1], hierarchy.first(checkNotNull(hierarchy.places[2].file)))
    }

    private fun savesTheSameWithLastSheetOnTop(name: String, moved: String, file: String) {
        val before = kicadSchematic(name)
        val onSheet = mutableListOf<Sheet>()
        before.fileAt(before.showing(moved).first())?.items?.forEach { _, item -> if (item is Sheet) onSheet += item }
        val last = onSheet.maxBy { it.at.y }
        val after = before.changingSheet(last.id) { it.copy(at = Point(it.at.x, -100_000)) }
        val path = checkNotNull(before.showing(file).first().file)
        assertEquals(before.hierarchy.first(path)?.path, after.hierarchy.first(path)?.path)
        assertContentEquals(saveSheet(before, path), saveSheet(after, path))
    }

    @Test
    fun ordinalPathIgnoresSheetSymbolPosition() =
        savesTheSameWithLastSheetOnTop("netlists/hierarchy_aliases/hierarchy_aliases", "hierarchy_aliases.kicad_sch", "sub2.kicad_sch")

    @Test
    fun ordinalPathStableInReplicatedHierarchy() =
        savesTheSameWithLastSheetOnTop("issue14787/issue14787", "Motor_Driver.kicad_sch", "VSENSE.kicad_sch")

    @Test
    fun testSheetListPageProperties() =
        assertEquals(listOf("1", "2", "3"), pages(kicadSchematic("netlists/complex_hierarchy/complex_hierarchy")))

    /** One schematic is part of another here, and each has numbers of its own in the files that they share. */
    @Test
    fun testEditPageNumbersInSharedDesign() {
        val inner = kicadSchematic("netlists/complex_hierarchy_shared/ampli_ht/ampli_ht")
        assertEquals(listOf("i", "ii"), pages(inner))
        val outer = kicadSchematic("netlists/complex_hierarchy_shared/complex_hierarchy")
        assertEquals(listOf("1", "2", "3", "4", "5"), pages(outer))
        val renamed = outer.withPages(outer.hierarchy.places.zip(listOf("A", "B", "C", "D", "E")).toMap())
        assertEquals(listOf("A", "B", "C", "D", "E"), pages(reload(saveSchematic(renamed), renamed).schematic))
    }

    @Test
    fun comparePageNumIsAntisymmetric() {
        for ((a, b) in listOf("1" to "01", "A1" to "A01")) {
            assertNotEquals(0, Hierarchy.comparePages(a, b))
            assertEquals(Hierarchy.comparePages(a, b), -Hierarchy.comparePages(b, a))
        }
    }

    @Test
    fun pathHumanReadableWithSlashes() {
        val supply = sheet.copy(fields = sheet.fields.map { if (it.kind == FieldKind.SHEET_NAME) it.withText("Power/Supply") else it })
        val inner = sheet.copy(
            id = Uuid.random(),
            fields = sheet.fields.map { if (it.kind == FieldKind.SHEET_FILE) it.withText("inner.kicad_sch") else it },
        )
        val outer = twoSheets(supply)
        val middle = SheetFile(Uuid.random(), items = Table.of(listOf(inner)))
        val schematic = outer.withFiles(outer.files + ("subsheet.kicad_sch" to middle) + ("inner.kicad_sch" to SheetFile(Uuid.random())))
        val place = schematic.hierarchy.downward.last()
        assertEquals("/Power/Supply/SubSheet/", texts(schematic).pathName(place))
        assertEquals("/Power{slash}Supply/SubSheet/", texts(schematic).pathName(place, forNet = true))
    }

    /** A schematic comes back the same from its files, whatever version they were. */
    @Test
    fun whatIsSavedLoadsAgain() {
        val names = listOf(
            "netlists/test_global_promotion/test_global_promotion",
            "netlists/complex_hierarchy/complex_hierarchy",
            "issue6588",
            "issue13591",
            "issue14787/issue14787",
            "variants/variants",
        )
        for (name in names) {
            val first = loadKicad(name)
            val saved = saveSchematic(first.schematic)
            val second = reload(saved, first.schematic)
            assertEquals(emptyList(), second.problems, name)
            val again = saveSchematic(second.schematic)
            for ((path, bytes) in saved) assertContentEquals(bytes, again[path], path)
        }
    }

    @Test
    fun projectNamesItsTopSheets() {
        val names = listOf("Main Sheet" to "main", "Power Sheet" to "power", "Interface Sheet" to "interface")
        val ids = names.map { Uuid.random() }
        val sheets = names.zip(ids) { (name, file), id -> """{"uuid": "$id", "name": "$name", "filename": "$file.kicad_sch"}""" }
        val text = """{"schematic": {"top_level_sheets": [${sheets.joinToString()}]}}"""
        val project = schematicProject("work/test_project.kicad_pro", Json.parse(text) as Json.Object)
        assertEquals(names.zip(ids) { (name, file), id -> TopSheetFile("work/$file.kicad_sch", id, name) }, project.tops)
    }
}
