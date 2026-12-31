package dittotrace.schematic.files

import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Margins
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.drawing.TitleBlock
import dittotrace.expressions.TextUse
import dittotrace.geometry.Point
import dittotrace.geometry.PointList
import dittotrace.geometry.Polyline
import dittotrace.model.LibraryId
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.schematic.Attributes
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Label
import dittotrace.schematic.NetFacts
import dittotrace.schematic.NetName
import dittotrace.schematic.PageReferences
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.RuleArea
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicTexts
import dittotrace.schematic.SheetFile
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.Symbol
import dittotrace.schematic.TableCell
import dittotrace.schematic.TextBoxContent
import dittotrace.schematic.TextOwner
import dittotrace.schematic.TextTable
import dittotrace.schematic.TopSheet
import dittotrace.schematic.Variant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

internal fun SchematicTexts.shown(text: String, place: SheetPlace): String = shown(text, TextOwner.OfSheet(place))

class SchematicTextsTest {
    private fun first(schematic: Schematic, reference: String): PlacedSymbol =
        PlacedSymbols(schematic).all.first { it.baseReference == reference }

    /** The [field] of the first symbol called [reference], as it reads in the [variant]. */
    private fun shown(schematic: Schematic, reference: String, field: String, variant: String = ""): String {
        val texts = texts(schematic, variant)
        val it = texts.symbols.all.first { it.baseReference == reference }
        return texts.shown(TextOwner.OfSymbol(it), it.symbol.fields.first { own -> own.name == field })
    }

    private fun Schematic.withText(id: Uuid, field: String, text: String) =
        changingSymbol(id) { symbol -> symbol.copy(fields = symbol.fields.map { if (it.name == field) it.withText(text) else it }) }

    @Test
    fun aDirectiveLabelTellsWhatTheAreasBelowItLeaveOut() {
        val corners = PointList.of(listOf(Point(0, 0), Point(1000, 0), Point(1000, 1000)))
        val area = RuleArea(Uuid(2, 1), Graphic(Figure.Polygon(Polyline(corners, closed = true))), Attributes(isNotFitted = true))
        val on = Label(Uuid(2, 2), Label.Kind.DIRECTIVE, StyledText("", TextFormat(Point(1000, 1000))), Point(500, 0))
        val beside = on.copy(id = Uuid(2, 3), at = Point(500, 100))
        val file = SheetFile(Uuid(2, 4), items = Table.of(listOf(area, on, beside)))
        val schematic = Schematic(mapOf("a" to file), listOf(TopSheet(file.id, "a")))
        val place = schematic.hierarchy.places.first()
        val texts = texts(schematic)
        val text = "\${DNP}/\${EXCLUDE_FROM_BOM}"
        assertEquals("DNP/", texts.shown(text, TextOwner.OfLabel(place, on)))
        assertEquals("/", texts.shown(text, TextOwner.OfLabel(place, beside)))
    }

    @Test
    fun variantFieldResolution() {
        val plain = kicadSchematic("variant_field_resolution/variant_field_resolution")
        val id = first(plain, "R1").symbol.id
        assertEquals("100R", shown(plain, "R1", "Value"))
        val footprint = "Resistor_SMD:R_0805_2012Metric"
        val schematic = plain.withVariant(id, "Multi", "Value" to "470R", "MPN" to "CUSTOM-MPN-123")
            .withVariant(id, "Other", "Value" to "10K").withVariant(id, "Foot", "Footprint" to footprint)
            .withInstance(id, plain.hierarchy.places.first()) {
                it.copy(variants = it.variants + ("BadAlt" to Variant(symbol = LibraryId.parse("nonexistent_lib:no_such_symbol"))))
            }
        assertEquals("470R", shown(schematic, "R1", "Value", "Multi"))
        assertEquals("CUSTOM-MPN-123", shown(schematic, "R1", "MPN", "Multi"))
        assertEquals("R1", shown(schematic, "R1", "Reference", "Multi"))
        assertEquals("10K", shown(schematic, "R1", "Value", "Other"))
        for (variant in listOf("BadAlt", "NoSuchVariant", "Foot")) assertEquals("100R", shown(schematic, "R1", "Value", variant))
        assertEquals(footprint, shown(schematic, "R1", "Footprint", "Foot"))
        assertEquals("Resistor_SMD:R_0402_1005Metric", shown(schematic, "R1", "Footprint", "Other"))
    }

    @Test
    fun variantOverrideResolvesTextVars() {
        val plain = kicadSchematic("variant_field_resolution/variant_field_resolution")
        val id = first(plain, "R1").symbol.id
        val part = shown(plain, "R1", "MPN")
        val fields = arrayOf("Value" to "\${MPN}-ALT", "Description" to "\${MPN}-DESC")
        val varied = plain.withVariant(id, "TextVars", *fields)
        assertEquals("$part-ALT", shown(varied, "R1", "Value", "TextVars"))
        assertEquals("$part-DESC", shown(varied, "R1", "Description", "TextVars"))
        val both = plain.withVariant(id, "TextVars", *fields, "MPN" to "REQUESTED-MPN")
            .withText(id, "Value", "\${MPN}-BASE").withText(id, "Description", "\${MPN}-BASE-DESC")
        assertEquals("$part-BASE", shown(both, "R1", "Value"))
        assertEquals("$part-BASE-DESC", shown(both, "R1", "Description"))
        assertEquals("REQUESTED-MPN-ALT", shown(both, "R1", "Value", "TextVars"))
        assertEquals("REQUESTED-MPN-DESC", shown(both, "R1", "Description", "TextVars"))
    }

    /** A symbol of the variant's own gives the fields that the variant says nothing of. */
    @Test
    fun variantSymbolGivesItsFields() {
        val plain = kicadSchematic("variant_field_resolution/variant_field_resolution")
        val it = first(plain, "R1")
        val drawn = assertNotNull(PlacedSymbols(plain).drawn(it))
        val source = LibraryId("Other", "R_10K")
        val other = drawn.copy(id = source, fields = drawn.fields.map { if (it.kind == FieldKind.VALUE) it.withText("10K") else it })
        val moved = other.copy(items = other.items.dropLast(1))
        val varied = plain.withInstance(it.symbol.id, it.place) { it.copy(variants = mapOf("Alt" to Variant(symbol = source))) }

        fun valueWith(symbol: dittotrace.schematic.LibrarySymbol): String {
            val files = varied.files.mapValues { (_, file) -> file.copy(symbols = file.symbols + (source.toString() to symbol)) }
            return shown(varied.withFiles(files), "R1", "Value", "Alt")
        }
        assertEquals("10K", valueWith(other))
        assertEquals("100R", valueWith(moved))
    }

    @Test
    fun sheetNameCrossReferenceResolvesCustomProperty() {
        val plain = kicadSchematic("issue13212")
        val child = plain.hierarchy.places[1]
        val schematic = plain.changingSheet(child.sheet?.id) { sheet ->
            sheet.copy(
                fields = sheet.fields.map { if (it.kind == FieldKind.SHEET_NAME) it.withText("ChildSheet") else it },
                properties = mapOf("Vendor" to "Acme"),
            )
        }
        val texts = texts(schematic)
        assertEquals("Acme", texts.shown("\${ChildSheet:PROPERTY.Vendor}", schematic.hierarchy.places.first()))
        assertEquals("Acme", texts.shown("\${${child.sheet?.id}:PROPERTY.Vendor}", schematic.hierarchy.places.first()))
        assertEquals("<Unresolved: Nobody>", texts.shown("\${Nobody:VALUE}", schematic.hierarchy.places.first()))
    }

    @Test
    fun sheetFieldVariantResolvesInsideSubsheet() {
        val plain = kicadSchematic("issue13212")
        val child = plain.hierarchy.places[1]
        val schematic = plain.changingSheet(child.sheet?.id) { sheet ->
            val instances = sheet.instances.map { it.copy(variants = mapOf("Alt" to Variant(fields = mapOf("Owner" to "ALT")))) }
            sheet.copy(fields = sheet.fields + userField("Owner", "BASE"), instances = instances)
        }
        val place = schematic.hierarchy.places[1]
        assertEquals("BASE", texts(schematic).shown("\${Owner}", place))
        assertEquals("ALT", texts(schematic, "Alt").shown("\${Owner}", place))
    }

    @Test
    fun customPropertiesReadAsTextVariables() {
        val plain = kicadSchematic("issue13212")
        val child = plain.hierarchy.places[1]
        val symbol = PlacedSymbols(plain).all.first()
        val cases = listOf(
            mapOf("My_Property" to "literal", "My Property" to "spaced") to "literal",
            mapOf("My_Property" to "literal-only") to "literal-only",
            mapOf("My Property" to "spaced-only") to "spaced-only",
        )
        for ((properties, expected) in cases) {
            val schematic = plain.changingSheet(child.sheet?.id) { it.copy(properties = properties) }
                .changingSymbol(symbol.symbol.id) { it.copy(properties = properties) }
            val texts = texts(schematic)
            assertEquals(expected, texts.shown("\${PROPERTY.My_Property}", schematic.hierarchy.places[1]))
            val placed = texts.symbols.all.first { it.symbol.id == symbol.symbol.id }
            assertEquals(expected, texts.shown("\${PROPERTY.My_Property}", TextOwner.OfSymbol(placed)))
        }
        val owned = plain.changingSheet(child.sheet?.id) { it.copy(fields = it.fields + userField("Owner", "Bob")) }
        assertEquals("Bob", texts(owned).shown("\${PROPERTY.Owner}", owned.hierarchy.places[1]))
    }

    @Test
    fun fieldCustomPropertyWinsOverSymbolProperty() {
        val plain = kicadSchematic("netlists/component_classes/component_classes")
        val it = PlacedSymbols(plain).all.first { !it.baseReference.startsWith("#") }
        val name = it.baseReference
        val vendor = mapOf("Vendor" to "field")
        val schematic = plain.changingSymbol(it.symbol.id) { symbol ->
            val fields = listOf(
                userField("Note", "\${PROPERTY.Vendor}").copy(properties = vendor),
                userField("Far", "\${$name:PROPERTY.Vendor}").copy(properties = vendor),
                userField("Other", "\${PROPERTY.Vendor}"),
            )
            symbol.copy(properties = mapOf("Vendor" to "parent"), fields = symbol.fields + fields)
        }
        assertEquals(listOf("field", "parent", "parent"), listOf("Note", "Far", "Other").map { field -> shown(schematic, name, field) })
    }

    @Test
    fun symbolPropertyReferencesUseTheExplicitPath() {
        val schematic = kicadSchematic("netlists/complex_hierarchy/complex_hierarchy")
        val texts = texts(schematic)
        for (it in texts.symbols.all) {
            assertEquals(
                texts.symbols.reference(it),
                texts.shown("\${PROPERTY.Reference}", TextOwner.OfSymbol(it)),
            )
        }
        val references = texts.symbols.all.groupBy({ it.symbol.id }, texts.symbols::reference)
        assertTrue(references.values.any { it.distinct().size > 1 })
    }

    @Test
    fun textVariableVARIANT() {
        val plain = kicadSchematic("variant_test/variant_test")
        val schematic = plain.withSettings(plain.settings.copy(variants = mapOf("MilitaryGrade" to "For the cold")))
        val place = schematic.hierarchy.places.first()
        val text = "\${VARIANT}/\${VARIANTNAME}/\${VARIANT_DESC}"
        assertEquals("MilitaryGrade/MilitaryGrade/For the cold", texts(schematic, "MilitaryGrade").shown(text, place))
        assertEquals("//", texts(schematic).shown(text, place))
    }

    @Test
    fun variantSpecificFieldDereferencing() {
        val plain = kicadSchematic("variant_test/variant_test")
        val it = PlacedSymbols(plain).all.first { !it.baseReference.startsWith("#") }
        val schematic = plain.withInstance(it.symbol.id, it.place) { own ->
            own.copy(variants = mapOf("MilitaryGrade" to Variant(Attributes(isNotFitted = true), mapOf("Value" to "1K-MIL"))))
        }
        val name = it.baseReference
        val texts = texts(schematic)
        assertEquals("1K-MIL", texts.shown("\${$name:VALUE:MilitaryGrade}", it.place))
        assertEquals("1K", texts.shown("\${$name:VALUE}", it.place))
        assertEquals("1K", texts.shown("\${$name:VALUE:NonExistentVariant}", it.place))
        val owner = TextOwner.OfSymbol(PlacedSymbols(schematic).all.first { other -> other.symbol.id == it.symbol.id })
        assertEquals("1K-MIL DNP", texts(schematic, "MilitaryGrade").shown("\${VALUE} \${DNP}", owner))
        assertEquals("1K ", texts.shown("\${VALUE} \${DNP}", owner))
    }

    @Test
    fun issue25508() {
        val schematic = kicadSchematic("issue25508/issue25508")
        val place = schematic.hierarchy.places.first()
        var label: Label? = null
        schematic.fileAt(place)?.items?.forEach { _, item -> if (item is Label && item.kind == Label.Kind.GLOBAL) label = item }
        assertEquals("foo ([?])", texts(schematic).shown(checkNotNull(label).text, TextOwner.OfLabel(place, checkNotNull(label))))
    }

    /** Variables that ask for nets have no text until the nets are known. */
    @Test
    fun netsAreEmptyUntilKnown() {
        val schematic = kicadSchematic("variant_test/variant_test")
        val symbols = PlacedSymbols(schematic)
        val it = symbols.all.first { !it.baseReference.startsWith("#") }
        val owner = TextOwner.OfSymbol(it)
        val facts = object : NetFacts {
            override fun netOfPin(place: SheetPlace, symbol: Uuid, number: String) = NetName("/A$number", "A$number", "Default")

            override fun netOfLabel(place: SheetPlace, label: Uuid): NetName? = null
        }
        val text = "\${NET_NAME(1)}|\${SHORT_NET_NAME(2)}|\${NET_CLASS(1)}"
        assertEquals("||", SchematicTexts(symbols, StoppedClock).shown(text, owner))
        assertEquals("/A1|A2|Default", SchematicTexts(symbols, StoppedClock, facts).shown(text, owner))
        assertEquals("<Unresolved: pin 99>", texts(schematic).shown("\${NET_NAME(99)}", owner))
    }

    @Test
    fun titleBlocksAndPagesAreVariables() {
        val plain = kicadSchematic("issue13212")
        val file = plain.tops.single().file
        val block = TitleBlock(title = "Board \${#} of \${KIND}", company = "Acme")
        val schematic = plain.withFile(file, plain.files.getValue(file).copy(titleBlock = block))
            .withSettings(plain.settings.copy(variables = mapOf("KIND" to "tests")))
        val place = schematic.hierarchy.places.first()
        val texts = texts(schematic)
        assertEquals(
            "Board 1 of tests, Acme, 1/${schematic.hierarchy.places.size}",
            texts.shown("\${TITLE}, \${COMPANY}, \${#}/\${##}", place),
        )
        assertEquals("2023-11-14", texts.shown("\${CURRENT_DATE}", place))
        assertEquals("/", texts.shown("\${SHEETPATH}", place))
    }

    @Test
    fun escapedTextVariableReachesTheSheetAsALiteral() {
        val schematic = kicadSchematic("variant_field_resolution/variant_field_resolution")
        val texts = texts(schematic)
        val place = schematic.hierarchy.places.first()
        fun frame(text: String, use: TextUse = TextUse.SHOWN) = texts.onFrame(text, place, "dittoTRACE 1", use)
        assertEquals("\${SOMEVAR}", frame("\\\${SOMEVAR}"))
        assertEquals("\\\${SOMEVAR}", frame("\\\${SOMEVAR}", TextUse.CHECKED))
        assertEquals("dittoTRACE 1, A4, variant_field_resolution.kicad_sch", frame("\${KICAD_VERSION}, \${PAPER}, \${FILENAME}"))
    }

    @Test
    fun cellsOfATableReadEachOther() {
        fun cell(text: String) = TableCell(Uuid.random(), TextBoxContent(userField("", text).content, Point.ZERO, Point.ZERO, Margins(0)))
        val written = listOf("\${CELL(\"B0\")}", "\${ADDR} on \${#}", "\${CELL(1, 0)}", "end")
        val table = TextTable(Uuid.random(), listOf(1, 1), listOf(1, 1), written.map(::cell))
        val schematic = kicadSchematic("variant_field_resolution/variant_field_resolution")
        val place = schematic.hierarchy.places.first()
        val shown = written.indices.map { texts(schematic).shown(written[it], TextOwner.OfCell(place, table, it / 2, it % 2)) }
        assertEquals(listOf("B0 on 1", "B0 on 1", "<Circular reference>", "end"), shown)
    }

    @Test
    fun intersheetReferencesUseTheRequestedInstance() {
        val project = kicadSchematic("issue23840/BusAndVectors")
        val places = project.showing("LEDs.kicad_sch").sortedBy { it.page.toInt() }
        assertEquals(2, places.map { it.page }.toSet().size)
        val source = project.files.getValue(project.tops[0].file).items.items.filterIsInstance<Label>().first {
            it.kind == Label.Kind.GLOBAL
        }
        for (isPerPage in listOf(false, true)) {
            val text = if (isPerPage) "R21_\${#}" else "R21_SHARED"
            val label = source.copy(id = Uuid.random(), content = source.content.copy(text = text))
            val path = checkNotNull(places[0].file)
            val file = project.files.getValue(path)
            val labelled = project.withFile(path, file.copy(items = file.items.edited { add(label) }))
            for (hasOwnPage in listOf(false, true)) {
                val style = PageReferences("", "", hasOwnPage)
                val texts = texts(labelled.withSettings(labelled.settings.copy(pageReferences = style)))
                for (place in places) {
                    val owner = TextOwner.OfLabel(place, label)
                    assertEquals(if (isPerPage) "R21_${place.page}" else text, texts.shown(text, owner))
                    val pages = places.map { it.page }.filter { if (it == place.page) hasOwnPage else !isPerPage }
                    assertEquals(pages.joinToString(","), texts.shown("\${INTERSHEET_REFS}", owner), "$isPerPage $hasOwnPage ${place.page}")
                }
            }
        }
    }

    @Test
    fun nestedLabelFieldsUseTheExplicitPath() {
        val project = kicadSchematic("issue23962/issue23962")
        var checked = 0
        for (place in project.hierarchy.places) {
            for (label in project.fileAt(place)?.items?.items.orEmpty().filterIsInstance<Label>()) {
                val field = label.fields.firstOrNull()?.takeIf { label.kind == Label.Kind.DIRECTIVE } ?: continue
                val named = label.copy(fields = listOf(field.withText("scope_\${SHEETNAME}")))
                val texts = texts(project)
                assertEquals("scope_${place.name}", texts.shown("\${${field.name}}", TextOwner.OfLabel(place, named)))
                checked++
            }
        }
        assertTrue(checked > 0)
    }
}
