package dittotrace.schematic.files

import dittotrace.drawing.LineStyle
import dittotrace.files.unpacked
import dittotrace.model.UuidPath
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Label
import dittotrace.schematic.Line
import dittotrace.schematic.Picture
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolOrientation
import dittotrace.syntax.SyntaxError
import dittotrace.testkit.kicadFile
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun SchematicFile.items(): List<SchematicItem> = buildList { sheet.items.forEach { _, item -> add(item) } }

private fun read(text: String) = readSchematicFile(text.encodeToByteArray())

private fun sheetOf(version: Int, content: String) = read("(kicad_sch (version $version) (generator eeschema) $content)")

class SchematicFileTest {
    /** KiCad wrote these files: they come out as they went in, but for the version. */
    @Test
    fun filesAreWrittenAsKicadWritesThem() {
        val paths = listOf(
            "$DATA/api_kitchen_sink.kicad_sch",
            "$DATA/hierarchy_driver_ranking/hierarchy_driver_ranking.kicad_sch",
            "$DATA/issue23840/LEDs.kicad_sch",
            "$DATA/similar_labels.kicad_sch",
            "$DATA/bus_alias_spaced/prefix_bus_alias.kicad_sch",
            "qa/data/pcbnew/net_chain_bridging_tuning_profiles.kicad_sch",
            "qa/data/downgrade/golden/current/body_styles.kicad_sch",
            "qa/data/downgrade/regressions/embedded_files/embedded_files.kicad_sch",
            "qa/data/downgrade/regressions/position_exclusion.kicad_sch",
        )
        for (path in paths) assertSameFile(path) { writeSchematicFile(readSchematicFile(it)) }
    }

    @Test
    fun fixedNamesAreTakenOnce() {
        val references = "(property \"Intersheetrefs\" \"%s\" (at %s 0 0))"
        val label = sheetOf(20260101, "(global_label \"A\" (at 0 0 0) ${references.replace("%s", "1")} ${references.replace("%s", "2")})")
        assertEquals(listOf("2"), (label.items().single() as Label).fields.map { it.text })
        val fields = "(property \"Description\" \"one\" (at 0 0 0)) (property \"DESCRIPTION\" \"two\" (at 0 0 0))"
        val symbol = sheetOf(20260101, "(symbol (lib_id \"Device:R\") (at 0 0 0) $fields)").items().single() as Symbol
        assertEquals("two", symbol.fields.single { it.name == "DESCRIPTION_1" }.text)
    }

    /** KiCad keeps the places of a sheet as they come, and has those of a symbol in order. */
    @Test
    fun placesOfASheetStayInTheirOrder() {
        val paths = listOf(3, 1, 2).map { "/00000000-0000-0000-0000-000000000009/00000000-0000-0000-0000-00000000000$it" }
        val instances = paths.joinToString("", "(instances (project \"p\"", "))") { "(path \"$it\" (page \"1\"))" }
        val names = "(property \"Sheetname\" \"s\" (at 0 0 0)) (property \"Sheetfile\" \"s.kicad_sch\" (at 0 0 0))"
        val file = sheetOf(20260101, "(sheet (at 0 0) (size 10 10) $names $instances)")
        val written = writeSchematicFile(file).decodeToString()
        assertEquals(paths, Regex("path \"(/.+)\"").findAll(written).map { it.groupValues[1] }.toList())
    }

    @Test
    fun filesThatKicadEmbeddedAreWhole() {
        val files = readSchematicFile(kicadFile("qa/data/downgrade/regressions/embedded_files/embedded_files.kicad_sch")).files.files
        assertTrue(files.isNotEmpty())
        for (file in files.values) assertNotNull(file.unpacked(), file.name)
    }

    @Test
    fun instancesOfVersionSixAreBelowTheRoot() {
        val file = readSchematicFile(kicadFile("$DATA/issue6588.kicad_sch"))
        assertTrue(file.symbolInstances.isNotEmpty())
        val root = UuidPath(listOf(file.sheet.id))
        val symbols = file.items().filterIsInstance<Symbol>().associateBy { it.id }
        for (old in file.symbolInstances) {
            val symbol = symbols.getValue(old.instance.path.steps.last())
            assertEquals(root + symbol.id, old.instance.path)
            assertEquals(old.value, symbol.field(FieldKind.VALUE)?.text)
        }
        assertEquals(root, file.sheetInstances.first().path)
    }

    @Test
    fun translatedFieldNameRoundTripsAsUntranslated() {
        val file = readSchematicFile(kicadFile("$DATA/issue24403_legacy_de.kicad_sch"))
        val label = file.items().single() as Label
        assertEquals(Label.Kind.DIRECTIVE, label.kind)
        assertEquals("HighSpeed", label.fields.single { it.name == "Netclass" }.text)
        val written = writeSchematicFile(file).decodeToString()
        assertTrue("\"Netclass\"" in written)
        assertFalse("\"Netzklasse\"" in written)
    }

    @Test
    fun untranslatedNetclassEmittedForTranslatedFieldName() {
        val file = readSchematicFile(kicadFile("$DATA/issue24403_legacy_de.kicad_sch"))
        val label = file.items().single() as Label
        val german = label.copy(fields = label.fields.map { it.copy(name = "Netzklasse") })
        val sheet = file.sheet.copy(items = file.sheet.items.edited { set(0, german) })
        val written = writeSchematicFile(file.copy(sheet = sheet)).decodeToString()
        assertTrue("\"Netclass\"" in written)
        assertFalse("\"Netzklasse\"" in written)
        assertTrue("HighSpeed" in written)
    }

    @Test
    fun isNetclassLabelFieldNameRecognisesTranslations() {
        fun nameOf(name: String): String {
            val label = sheetOf(20260101, "(label \"a\" (at 0 0 0) (property \"$name\" \"x\" (at 0 0 0)))").items().single() as Label
            return label.fields.single().name
        }
        for (name in listOf("Netclass", "Net Class", "Netzklasse", "Classe de xarxa", "Classe d'Equipot", "Clase de red", "网络类")) {
            assertEquals("Netclass", nameOf(name))
        }
        for (name in listOf("Component Class", "Reference")) assertEquals(name, nameOf(name))
    }

    @Test
    fun aLineOfTwoPointsIsALine() {
        fun lineOf(version: Int) =
            sheetOf(version, "(polyline (pts (xy 0 0) (xy 1 2)) (stroke (width 0) (type default)))").items().single() as Line
        assertEquals(Line.Kind.NOTE, lineOf(20260101).kind)
        assertEquals(LineStyle.DEFAULT, lineOf(20260101).stroke.style)
        assertEquals(LineStyle.DASH, lineOf(20211123).stroke.style)
        assertFailsWith<SyntaxError> { sheetOf(20260101, "(polyline (pts (xy 0 0)))") }
    }

    @Test
    fun symbolsLieAsKicadWritesThem() {
        for (orientation in SymbolOrientation.entries) {
            val mirror = if (orientation.isMirrored) "(mirror ${if (orientation.isMirroredSideways) "y" else "x"})" else ""
            val file = sheetOf(20260101, "(symbol (lib_id \"a:b\") (at 1 2 ${orientation.quarters * 90}) $mirror (unit 1))")
            assertEquals(orientation, (file.items().single() as Symbol).orientation)
            assertEquals(orientation, (readSchematicFile(writeSchematicFile(file)).items().single() as Symbol).orientation)
        }
    }

    @Test
    fun aPictureKeepsItsSizeFromBeforeItsDensityCounted() {
        val png = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAACXBIWXMAAA7EAAAOxAGVKw4bAAAADUlEQVQImWNgYG" +
            "BgAAAABQABh6FO1AAAAABJRU5ErkJggg=="
        fun scaleOf(version: Int) = (sheetOf(version, "(image (at 0 0) (scale 2) (data \"$png\"))").items().single() as Picture).scale
        assertEquals(2.0, scaleOf(20260623))
        // The picture has 3780 pixels in a metre: 37.8 in a centimetre, of which KiCad once dropped the fraction.
        assertEquals(2.0 * 96 / 94, scaleOf(20260622))
        assertEquals(2.0 * 96 / 300, scaleOf(20230121))
    }

    @Test
    fun aFileFromTheFutureIsRefused() {
        val error =
            assertFailsWith<SyntaxError> { read("(kicad_sch (version 99999999) (generator \"eeschema\") (generator_version \"12.0\"))") }
        assertTrue("99999999" in error.reason)
        assertNull(sheetOf(20260101, "(sheet_instances)").page)
    }

    @Test
    fun brokenFilesAreRefused() {
        val paths = listOf(
            "qa/data/downgrade/regressions/incomplete_hierarchy/broken",
            "qa/resources/linux/mimeFiles/kicad/schematicFiles/kicadsch",
        )
        for (path in paths) {
            assertFailsWith<SyntaxError> { readSchematicFile(kicadFile("$path.kicad_sch")) }
        }
    }
}
