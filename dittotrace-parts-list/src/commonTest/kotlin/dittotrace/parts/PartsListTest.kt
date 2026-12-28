package dittotrace.parts

import dittotrace.expressions.Surroundings
import dittotrace.files.Json
import dittotrace.packing.Zip
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.SchematicTexts
import dittotrace.schematic.files.loadSchematicProject
import dittotrace.testkit.kicadFile
import dittotrace.testkit.kicadText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PartsListTest {
    private object StillWorld : Surroundings {
        override fun now(): Long = 0

        override fun clockOffset(time: Long): Int = 0

        override fun random(): Double = 0.5
    }

    private fun source(path: String, variant: String = ""): PartsSource {
        val project = checkNotNull(loadSchematicProject("qa/data/$path.kicad_sch") { runCatching { kicadFile(it) }.getOrNull() })
        return PartsSource(SchematicTexts(PlacedSymbols(project.schematic, variant), StillWorld))
    }

    private val variants = "cli/variants/variants"
    private val twoColumns = PartsListOptions(
        listOf(PartsColumn(PartsColumn.REFERENCE, "Refs"), PartsColumn("Value")),
        isGrouped = false,
    )

    @Test
    fun eachVariantHasAListOfItsOwn() {
        val options = twoColumns.copy(withoutUnfitted = true)
        for ((variant, name) in listOf("" to "default", "Variant 1" to "v1", "Variant2" to "v2")) {
            val expected = kicadText("qa/data/cli/variants/variants_$name.bom.csv").replace("\r\n", "\n")
            assertEquals(expected, PartsList(source(variants, variant), options).text(PartsTextFormat(rangeMark = "-")))
            val marked = PartsList(source(variants, variant), options).text(PartsTextFormat(rangeMark = "-", hasByteOrderMark = true))
            assertEquals("\uFEFF" + expected, marked)
        }
    }

    @Test
    fun excludedPartsAreListedWhereAsked() {
        val options = twoColumns.copy(filter = "JP*", withExcluded = true)
        assertEquals("\"Refs\",\"Value\"\n\"JP1\",\"JUMPER\"\n", PartsList(source(variants), options).text())
        assertEquals("\"Refs\",\"Value\"\n", PartsList(source(variants), options.copy(withExcluded = false)).text())
    }

    @Test
    fun filtersTakeTextWildcardsAndExpressions() {
        fun references(filter: String, scope: PartsListOptions.FilterScope = PartsListOptions.FilterScope.REFERENCE) =
            PartsList(source(variants), twoColumns.copy(filter = filter, filterScope = scope)).lines.flatMap { it.references }
        assertEquals(listOf("C2"), references("c2").filter { it.length == 2 })
        assertEquals(setOf("C1", "C3"), references("^c[13]$").toSet())
        assertEquals(setOf("C1", "C3"), references("/c[13]/").toSet())
        assertEquals(emptyList(), references("c[13]"))
        assertContains(references("220uF", PartsListOptions.FilterScope.SHOWN_COLUMNS), "C2")
        assertEquals(emptyList(), references("220uF"))
    }

    @Test
    fun equalPartsShareALine() {
        val source = source(variants)
        val single = PartsList(source, PartsListOptions.USUAL.copy(isGrouped = false))
        val grouped = PartsList(source, PartsListOptions.USUAL)
        assertEquals(single.lines.size, grouped.lines.sumOf { it.quantity })
        assertEquals(
            grouped.lines.size,
            grouped.lines.map { line ->
                listOf("Value", "Footprint", "\${DNP}").map { line.text(it) }
            }.toSet().size,
        )
        assertEquals(listOf("Reference", "Value", "Datasheet", "Footprint", "Qty", "DNP"), grouped.titles)
        val numbers = PartsList(source, PartsListOptions(listOf(PartsColumn(PartsColumn.ITEM_NUMBER)), isGrouped = false)).rows()
        assertEquals((1..numbers.size).map { listOf("$it") }, numbers)
    }

    @Test
    fun linesAreSortedByTheSizeOfValues() {
        val options = PartsListOptions(listOf(PartsColumn(PartsColumn.REFERENCE), PartsColumn("Value")), sortedBy = "Value", filter = "C")
        val rising = PartsList(source(variants), options.copy(isGrouped = false)).lines.map { it.text("Value") }
        assertTrue(rising.indexOf("100µF") < rising.indexOf("220uF"))
        val falling = PartsList(source(variants), options.copy(isGrouped = false, isAscending = false)).lines.map { it.text("Value") }
        assertEquals(rising.reversed(), falling)
    }

    @Test
    fun aSheetThatIsNotFittedTakesItsPartsWithIt() {
        val source = source("eeschema/test_issue24663_sheet_dnp")
        val options =
            PartsListOptions(listOf(PartsColumn(PartsColumn.NOT_FITTED)), filterScope = PartsListOptions.FilterScope.SHOWN_COLUMNS)
        assertEquals(listOf(listOf("DNP")), PartsList(source, options.copy(filter = "DNP")).rows())
        assertEquals(emptyList(), PartsList(source, options.copy(filter = "1")).rows())
        assertEquals(emptyList(), PartsList(source, options.copy(withoutUnfitted = true)).rows())
    }

    @Test
    fun aVariantChangesValues() {
        val options = twoColumns.copy(filter = "R*")
        fun values(variant: String) = PartsList(source("eeschema/issue24217/issue24217", variant), options).rows().associate {
            it[0] to
                it[1]
        }
        assertEquals(listOf("6k2", "1M"), values("").let { listOf(it["R1"], it["R3"]) })
        assertEquals(listOf("10k", "2M"), values("H0").let { listOf(it["R1"], it["R3"]) })
    }

    @Test
    fun presetsOfAProjectAreRead() {
        val preset = Json.parse(
            """{"name": "mine", "fields_ordered": [{"name": "Reference", "label": "Refs", "show": true, "group_by": false},
            {"name": "Value", "label": "Value", "show": false, "group_by": true}], "sort_field": "Value", "sort_asc": false,
            "filter_string": "R", "filter_scope": 1, "group_symbols": true, "exclude_dnp": true, "include_excluded_from_bom": true}""",
        ) as Json.Object
        val expected = PartsListOptions(
            listOf(PartsColumn("Reference", "Refs"), PartsColumn("Value", isShown = false, isGrouping = true)),
            sortedBy = "Value",
            isAscending = false,
            filter = "R",
            filterScope = PartsListOptions.FilterScope.SHOWN_COLUMNS,
            withoutUnfitted = true,
            withExcluded = true,
        )
        assertEquals(expected, PartsListOptions.of(preset))
        val format = Json.parse("""{"field_delimiter": ";", "string_delimiter": "'", "ref_delimiter": " ", "keep_tabs": true}""")
        assertEquals(PartsTextFormat(";", "'", " ", keepsTabs = true), PartsTextFormat.of(format as Json.Object))
    }

    @Test
    fun aWorkbookIsAnArchiveOfItsFiles() {
        val list = PartsList(source(variants), PartsListOptions.USUAL)
        val files = Zip.read(list.workbook()).associate { it.name to it.bytes.decodeToString() }
        assertEquals(list.workbookFiles(PartsTextFormat.COMMAS), files)
    }

    @Test
    fun aWorkbookHasTitlesAndNumbers() {
        val sheet = PartsList(
            source(variants),
            PartsListOptions.USUAL,
        ).workbookFiles(PartsTextFormat()).getValue("xl/worksheets/sheet1.xml")
        assertContains(sheet, "<c r=\"A1\" s=\"1\" t=\"inlineStr\"><is><t xml:space=\"preserve\">Reference</t></is></c>")
        assertContains(sheet, Regex("<c r=\"E2\"><v>\\d+</v></c>"))
        assertFalse(Regex("&(?!amp;|lt;|gt;)").containsMatchIn(sheet))
    }

    @Test
    fun aColumnTakesTheFirstFieldThatHasAText() {
        fun footprints(column: PartsColumn) =
            PartsList(source(variants), PartsListOptions(listOf(column), isGrouped = false)).rows().flatten().sorted()
        val named = footprints(PartsColumn("Footprint"))
        assertTrue(named.any { ':' in it })
        assertEquals(named, footprints(PartsColumn("No such field", otherNames = listOf("Nor this", "Footprint", "Value"))))
        assertEquals(named.map { it.substringAfter(':') }.sorted(), footprints(PartsColumn("Footprint", isWithoutLibrary = true)))
    }

    @Test
    fun oneColumnCanTellAloneWhatIsTheSame() {
        val columns = listOf(PartsColumn(PartsColumn.REFERENCE), PartsColumn("Value", isGrouping = true), PartsColumn("Footprint"))
        fun lines(telling: String?) = PartsList(source(variants), PartsListOptions(columns, tellingColumn = telling)).lines
        val byFootprint = lines("Footprint")
        val named = byFootprint.map { it.text("Footprint") }.filter { it.isNotEmpty() }
        assertEquals(named.distinct(), named)
        assertTrue(byFootprint.any { ',' in it.text("Value") })
        assertEquals(lines(null).map { it.references }, lines("No such field").map { it.references })
    }

    @Test
    fun longLinesAreSplit() {
        val whole = PartsList(source(variants), PartsListOptions.USUAL)
        val split = PartsList(source(variants), PartsListOptions.USUAL.copy(mostOnLine = 2))
        assertTrue(whole.lines.any { it.quantity > 2 } && split.lines.all { it.quantity <= 2 })
        assertEquals(whole.lines.flatMap { it.references }.sorted(), split.lines.flatMap { it.references }.sorted())
    }

    @Test
    fun housesGetTheirOwnColumns() {
        val source = source(variants)
        fun titles(house: AssemblyHouse) = PartsList(source, house.parts).titles
        assertEquals(listOf("Comment", "Designator", "Footprint", "JLCPCB Part #", "Quantity"), titles(AssemblyHouse.JLCPCB))
        assertEquals(
            listOf("Line#", "Designator", "Quantity", "Manufacturer", "MPN", "Value", "Description", "Package"),
            titles(AssemblyHouse.PCBWAY),
        )
        for (house in AssemblyHouse.ALL) assertTrue(house.parts.columns.any { it.name == house.numberField }, house.name)
    }
}
