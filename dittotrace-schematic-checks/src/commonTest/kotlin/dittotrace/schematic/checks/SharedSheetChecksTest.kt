package dittotrace.schematic.checks

import dittotrace.geometry.Point
import dittotrace.model.LibraryId
import dittotrace.model.Lookup
import dittotrace.model.Uuid
import dittotrace.schematic.AssociatedFootprint
import dittotrace.schematic.BusEntry
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Label
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.Line
import dittotrace.schematic.PinMap
import dittotrace.schematic.PinType
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolParity
import dittotrace.schematic.Variant
import dittotrace.schematic.files.readSymbolLibrary
import dittotrace.schematic.withPages
import dittotrace.testkit.kicadFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Checks of what a file has that two sheets show, each with its own page, references and units, as KiCad's tests have them. */
class SharedSheetChecksTest {
    private class TestLibraries(
        val symbols: Map<LibraryId, LibrarySymbol> = emptyMap(),
        override val isWhole: Boolean = true,
        val pads: (LibraryId) -> Lookup<Set<String>> = { Lookup.NoLibrary },
    ) : Libraries {
        override fun symbol(id: LibraryId): Lookup<LibrarySymbol> = when {
            id in symbols -> Lookup.Found(symbols.getValue(id))
            symbols.keys.any { it.library == id.library } -> Lookup.NoItem
            else -> Lookup.NoLibrary
        }

        override fun footprint(id: LibraryId) = pads(id)
    }

    private fun amplifiers(libraries: Libraries? = null) = kicadProject("legacy_hierarchy/legacy_hierarchy", libraries)

    private fun Checked.shared(): List<SheetPlace> = places("ampli_ht.kicad_sch").also { assertEquals(2, it.size) }

    private fun Checked.top() = schematic.hierarchy.places[0]

    private fun Checked.symbol(place: SheetPlace, isWanted: (LibrarySymbol) -> Boolean = { true }) =
        items<Symbol>(place).first { isWanted(checkNotNull(file(place).librarySymbol(it))) }

    private fun List<Violation>.about(id: Uuid) = filter { it.items[0] == id }

    @Test
    fun spacesAroundTheNameOfAFieldAreFoundOnEverySheet() {
        val project = amplifiers()
        val places = project.shared()
        val symbol = project.symbol(places[0])
        val sheet = checkNotNull(places[0].sheet)
        fun set(name: String, at: Point) {
            project.edit(places[0], symbol.id) { symbol.copy(fields = symbol.fields + field(name, "", at)) }
            project.edit(project.top(), sheet.id) { sheet.copy(fields = sheet.fields + field(name, "", at)) }
        }

        fun check(at: Point) {
            val found = project.find(Check.FIELD_NAME_SPACE)
            assertEquals(3, found.size)
            assertEquals(places.map { it.path }.toSet(), found.about(symbol.id).map { it.sheet }.toSet())
            assertEquals(listOf(project.top().path), found.about(sheet.id).map { it.sheet })
            assertTrue(found.all { it.at == at && " Extra " in it.text })
        }
        set(" Extra ", Point(1000000, 3000000))
        check(Point(1000000, 3000000))
        set("Extra", Point(1500000, 3000000))
        assertEquals(emptyList(), project.find())
        set(" Extra ", Point(1700000, 3000000))
        check(Point(1700000, 3000000))
    }

    @Test
    fun aNetClassOfASheetWithoutWiresIsLookedFor() {
        val project = amplifiers()
        val top = project.top()
        val sheet = project.items<Sheet>(top)[0]
        project.edit(top) { it.takeIf { item -> item.id == sheet.id } }
        project.edit(top, sheet.id) { sheet.copy(pins = emptyList(), fields = sheet.fields + field("Netclass", "Nowhere")) }
        val found = project.find(Check.UNDEFINED_NET_CLASS).single()
        assertEquals(listOf(sheet.id) to sheet.at, found.items to found.at)
        assertEquals(top.path, found.sheet)
        assertEquals("Netclass Nowhere is not defined", found.text)
    }

    @Test
    fun aVariantGivesASymbolAnotherNetClassOnOneSheet() {
        val project = amplifiers()
        val places = project.shared()
        val symbol = project.symbol(places[0])
        project.edit(places[0], symbol.id) {
            symbol.copy(
                fields = symbol.fields + field("Netclass", "Default"),
                instances = symbol.instances.map {
                    if (it.path ==
                        places[0].path
                    ) {
                        it.copy(variants = mapOf("other" to Variant(symbol.attributes, mapOf("Netclass" to "Nowhere"))))
                    } else {
                        it
                    }
                },
            )
        }
        project.variant = "other"
        val found = project.find(Check.UNDEFINED_NET_CLASS).single()
        assertEquals(listOf(symbol.id) to places[0].path, found.items to found.sheet)
        project.variant = ""
        assertEquals(emptyList(), project.find())
    }

    @Test
    fun endsOffTheGridAreFoundOnceForAFile() {
        val project = kicadProject("unconnected_bus_entry_qa")
        val top = project.top()
        val grid = project.settings.grid
        fun isOn(p: Point) = p.x % grid == 0 && p.y % grid == 0
        val wire = project.items<Line>(top).first { it.kind == Line.Kind.WIRE && isOn(it.start) && isOn(it.end) }
        val entry = project.items<BusEntry>(top).first { isOn(it.at) && isOn(it.end) }
        val step = Point(1, 1)
        fun found(id: Uuid) = project.find(Check.OFF_GRID).about(id).map { it.at }.toSet()
        for (isStartOff in listOf(true, false)) {
            val moved = wire.copy(start = if (isStartOff) wire.start + step else wire.start, end = wire.end + step)
            project.edit(top, wire.id) { moved }
            project.edit(top, entry.id) { entry.copy(at = entry.at + step) }
            assertEquals(setOf(if (isStartOff) moved.start else moved.end), found(wire.id))
            assertEquals(setOf(entry.at + step, entry.end + step), found(entry.id))
            project.edit(top, wire.id) { wire }
            project.edit(top, entry.id) { entry }
            assertEquals(emptySet(), found(wire.id) + found(entry.id))
        }
        val shared = amplifiers()
        val place = shared.shared()[0]
        val line = shared.items<Line>(place).first { it.kind == Line.Kind.WIRE }
        shared.edit(place, line.id) { line.copy(start = Point(line.start.x / grid * grid + 1, line.start.y)) }
        val fault = shared.find(Check.OFF_GRID).about(line.id).single()
        shared.settings = shared.settings.copy(exclusions = listOf(fault.toExclusion("kept")))
        assertEquals("kept", shared.find().about(line.id).single().exclusion?.comment)
    }

    @Test
    fun labelsAndSheetPinsMustHaveEachOther() {
        val project = kicadProject("issue24201/issue24201")
        val inside = project.schematic.hierarchy.places.first { it.parent != null && project.items<Label>(it).any(::isPort) }
        val port = project.items<Label>(inside).first(::isPort)
        project.edit(inside, port.id) { port.copy(content = styled("UNMATCHED")) }
        val found = project.find(Check.SHEET_PIN_MISMATCH)
        assertEquals(2, found.size)
        assertTrue(found.all { it.itemSheets == listOf(it.sheet) })

        val top = project.top()
        val roots = List(2) { port.copy(id = Uuid.random(), content = styled("ROOT_PORT"), at = Point(1000000 + it * 10000, 1000000)) }
        project.add(top, *roots.toTypedArray())
        val ids = roots.map { it.id }.toSet()
        assertEquals(emptyList(), project.find(Check.SHEET_PIN_MISMATCH).filter { it.items[0] in ids })
        val loose = project.find(Check.PIN_NOT_CONNECTED).filter { it.items[0] in ids }
        assertEquals(2, loose.size)
        assertTrue(loose.all { !it.isOfOnePlace && it.itemSheets.isEmpty() })
        project.settings = project.settings.copy(exclusions = loose.map { it.toExclusion() })
        assertTrue(project.find().filter { it.items[0] in ids }.all { it.isExcluded })
    }

    private fun isPort(label: Label) = label.kind == Label.Kind.HIERARCHICAL

    @Test
    fun aSheetPinOnNothingIsFound() {
        val project = kicadProject("issue24201/issue24201")
        val sheet = project.items<Sheet>(project.top())[0]
        val far = Point(1000000, 1000000)
        project.edit(project.top(), sheet.id) { sheet.copy(at = sheet.at + far, pins = sheet.pins.map { it.copy(at = it.at + far) }) }
        val pin = sheet.pins[0]
        val found = project.find(Check.PIN_NOT_CONNECTED).about(pin.id).single()
        assertEquals(pin.at + far, found.at)
        assertEquals(listOf(project.top().path), found.itemSheets)
    }

    @Test
    fun namesOfSheetsAreComparedAsTheyAreShown() {
        val project = kicadProject("issue25112/issue25112")
        val parents = project.places("level1.kicad_sch")
        val (first, second) = project.items<Sheet>(parents[0])
        fun rename(sheet: Sheet, name: String) = project.edit(parents[0], sheet.id) { sheet.withText(FieldKind.SHEET_NAME, name) }
        fun found() = project.find(Check.DUPLICATE_SHEET_NAME)
        rename(first, "DuplicateChild")
        rename(second, "DistinctChild")
        assertEquals(0, found().size)
        rename(second, "duplicatechild")
        assertEquals(parents.map { it.path }.toSet(), found().map { it.sheet }.toSet())
        assertTrue(
            found().all {
                it.items == listOf(first.id, second.id) && it.at == first.at && it.itemSheets == listOf(it.sheet, it.sheet)
            },
        )
        rename(first, "Child42")
        rename(second, "Child\${#}")
        val children = project.schematic.hierarchy.places.filter { it.sheet?.id == second.id }
        project.schematic = project.schematic.withPages(children.zip(listOf("42", "43")).toMap())
        assertEquals(listOf(checkNotNull(children[0].parent).path), found().map { it.sheet })
    }

    private fun Sheet.withText(kind: FieldKind, text: String) = copy(
        fields = fields.map { if (it.kind == kind) it.withText(text) else it },
    )

    @Test
    fun aNewValueOfAVariableIsSeen() {
        val project = kicadProject("issue24201/issue24201")
        val inside = project.schematic.hierarchy.places.first { it.parent != null && project.items<Label>(it).any(::isPort) }
        val port = project.items<Label>(inside).first(::isPort)
        project.edit(inside, port.id) { port.copy(content = styled("\${PORT}")) }
        fun found(value: String): List<Violation> {
            project.schematic = project.schematic.run { withSettings(settings.copy(variables = mapOf("PORT" to value))) }
            return project.find(Check.SHEET_PIN_MISMATCH)
        }
        assertEquals(0, found(port.text).size)
        val faults = found("CHANGED")
        assertEquals(2, faults.size)
        project.settings = project.settings.copy(exclusions = faults.map { it.toExclusion() })
        assertTrue(project.find().all { it.isExcluded })
        assertEquals(0, found(port.text).size)
    }

    @Test
    fun aUnitThatOneSheetShowsHasItsOwnPins() {
        val project = amplifiers()
        val places = project.shared()
        val symbol = project.symbol(places[0]) { it.unitCount > 1 }
        val units = symbol.numbered(places[0].path, unit = 1).numbered(places[1].path, unit = 2)
        project.edit(places[0], symbol.id) { units.copy(pins = units.pins.map { if (it.number == "5") it.copy(number = "1[") else it }) }
        project.editLibrary(places[0], symbol) {
            it.copy(items = it.items.map { item -> if (item is LibraryPin && item.number == "5") item.copy(number = "1[") else item })
        }
        val pin = symbol.pins.first { it.number == "5" }
        assertEquals(listOf(places[1].path), project.find(Check.STACKED_PIN_SYNTAX).about(pin.id).map { it.sheet })
    }

    @Test
    fun aGroundPinIsCheckedOnTheSheetThatShowsItsUnit() {
        val project = amplifiers()
        val places = project.shared()
        val place = places[0]
        val all = project.items<Symbol>(place)
        val symbol = project.symbol(place) { it.unitCount > 1 }
        val moved = symbol.numbered(places[0].path, unit = 1).numbered(places[1].path, unit = 2).copy(
            at =
            symbol.at + Point(1000000, 2000000),
        )
        val drawn = checkNotNull(project.file(place).librarySymbol(symbol))
        val selected = drawn.pins.first { it.number == "5" && it.unit == 2 }
        project.edit(place, symbol.id) { moved }
        project.editLibrary(place, symbol) {
            it.copy(
                items = it.items.map { item ->
                    if (item ===
                        selected
                    ) {
                        selected.copy(name = "GND", type = PinType.POWER_INPUT)
                    } else {
                        item
                    }
                },
            )
        }
        for ((value, number) in listOf("GND" to "4", "+12V" to "5")) {
            val power = all.first { it.field(FieldKind.VALUE)?.text == value }
            val pin = checkNotNull(project.file(place).librarySymbol(power)).pins.single()
            val target = moved.placed(drawn.pins.first { it.number == number }.at)
            project.edit(place, power.id) { power.copy(at = power.at + target - power.placed(pin.at)) }
        }
        val id = symbol.pins.first { it.number == "5" }.id
        val found = project.find(Check.GROUND_PIN_NOT_GROUND).about(id).single()
        assertEquals(places[1].path to moved.placed(selected.at), found.sheet to found.at)
    }

    @Test
    fun textsTellOfFaults() {
        val project = kicadProject("issue24442")
        val found = project.find(Check.NOTED_ERROR, Check.NOTED_WARNING, Check.UNRESOLVED_VARIABLE).groupBy({ it.check }, { it.text })
        assertEquals(setOf(Check.NOTED_ERROR, Check.NOTED_WARNING), found.keys)
        fun has(check: Check, vararg texts: String) = texts.all { text -> found.getValue(check).any { text in it } }
        assertEquals(listOf(2, 2), found.values.map { it.size })
        assertTrue(has(Check.NOTED_ERROR, "start_of_text", "placeholder_text"))
        assertTrue(has(Check.NOTED_WARNING, "this_is_warning", "embedded_warning"))
        assertFalse(has(Check.NOTED_ERROR, "not_a_real_error"))
    }

    @Test
    fun aTextIsCheckedOnEverySheetThatShowsIt() {
        val project = amplifiers()
        val places = project.shared()
        val symbol = project.symbol(places[0])
        project.settings = only(Check.NOTED_ERROR, Check.NOTED_WARNING, Check.UNRESOLVED_VARIABLE)
        fun found(text: String, at: Point = symbol.at): List<Violation> {
            project.edit(places[0], symbol.id) { symbol.copy(fields = symbol.fields + field("Note", text, at)) }
            return project.find().about(symbol.id).also { all ->
                assertEquals(places.map { it.path }.toSet(), all.map { it.sheet }.toSet())
                assertTrue(all.all { it.at == at && it.itemSheets == listOf(it.sheet) })
            }
        }
        val cases = mapOf(
            "\${ERC_WARNING Captured}" to Check.NOTED_WARNING,
            "\${ERC_ERROR Captured}" to Check.NOTED_ERROR,
            "\${NoSuchVariable}" to Check.UNRESOLVED_VARIABLE,
        )
        for ((text, check) in cases) {
            val faults = found(text)
            assertEquals(listOf(check, check), faults.map { it.check })
            project.settings = project.settings.copy(exclusions = listOf(faults[0].toExclusion("kept")))
            assertEquals(1, found(text).count { it.isExcluded })
            project.settings = project.settings.copy(exclusions = emptyList())
        }
        assertEquals(2, found("\${ERC_WARNING Captured}", symbol.at + Point(254000, 254000)).size)
    }

    /** The text that names a footprint after the page it is on, and what is found of it on each page. */
    private fun faultsByPage(project: Checked, footprint: String, vararg checks: Check): List<List<Violation>> {
        val places = project.shared()
        val symbol = project.symbol(places[0]) { !it.isPower }
        project.edit(places[0], symbol.id) { symbol.withText(FieldKind.FOOTPRINT, footprint) }
        val found = project.find(*checks).about(symbol.id)
        assertTrue(found.all { it.at == symbol.at && it.itemSheets == listOf(it.sheet) })
        return places.map { place -> found.filter { it.sheet == place.path } }
    }

    @Test
    fun footprintsAreLookedForInTheirLibraries() {
        val page = amplifiers().shared()[0].page
        val project = amplifiers(
            TestLibraries {
                when {
                    it.library == "Present" || it.name != page -> Lookup.Found(setOf("1"))
                    it.library == "NoLibrary" -> Lookup.NoLibrary
                    it.library == "Disabled" -> Lookup.Disabled
                    else -> Lookup.NoItem
                }
            },
        )

        fun texts(footprint: String) = faultsByPage(project, footprint, Check.FOOTPRINT_MISSING).map { all -> all.map { it.text } }
        val missing = "The current configuration does not include the footprint library 'NoLibrary'"
        assertEquals(listOf(listOf(missing), listOf(missing)), texts("NoLibrary:$page"))
        assertEquals(listOf(listOf(missing), emptyList()), texts("NoLibrary:\${#}"))
        val disabled = "The footprint library 'Disabled' is not enabled in the current configuration"
        assertEquals(listOf(listOf(disabled), emptyList()), texts("Disabled:\${#}"))
        assertEquals(listOf(listOf("Footprint '$page' not found in library 'Missing'"), emptyList()), texts("Missing:\${#}"))
        assertEquals(listOf(emptyList(), emptyList()), texts("Present:\${#}"))
        val ofOnePage = faultsByPage(project, "NoLibrary:$page").flatten().map { it.toExclusion() }
        val ofEvery = ofOnePage[0].copy(sheet = null, itemSheets = emptyList())
        for ((exclusion, count) in ofOnePage.map { it to 1 } + (ofEvery to 2)) {
            project.settings = project.settings.copy(exclusions = listOf(exclusion))
            assertEquals(count, project.find().count { it.exclusion == exclusion })
        }
    }

    @Test
    fun footprintFiltersFollowThePage() {
        val project = amplifiers()
        val (first, second) = project.shared()
        val symbol = project.symbol(first) { !it.isPower }
        project.editLibrary(first, symbol) { it.copy(footprintFilters = listOf("Acceptance:${first.page}")) }
        fun faults() = faultsByPage(project, "Acceptance:\${#}", Check.FOOTPRINT_FILTERED).map { it.size }
        assertEquals(listOf(0, 1), faults())
        project.schematic = project.schematic.withPages(mapOf(first to second.page, second to first.page))
        assertEquals(1, project.shared().zip(faults()).single { it.second == 1 }.first.page.compareTo(first.page))
        project.edit(project.top(), checkNotNull(second.sheet).id) { null }
        assertEquals(1, project.places("ampli_ht.kicad_sch").size)
        project.find()
    }

    @Test
    fun pinsWithoutAPadAreFoundOnTheirPage() {
        val page = amplifiers().shared()[0].page
        val project = amplifiers(TestLibraries { Lookup.Found(if (it.name == page) setOf("NONE") else setOf("1", "2")) })
        val (first, _) = project.shared()
        val symbol = project.symbol(first) { it.name == "R" }
        project.editLibrary(first, symbol) { it.copy(footprints = listOf(AssociatedFootprint(LibraryId("Acceptance", page)))) }
        project.edit(first, symbol.id) { symbol.withText(FieldKind.FOOTPRINT, "Acceptance:\${#}") }
        val ids = symbol.pins.map { it.id }.toSet()
        fun found() = project.find(Check.PIN_MAP_PIN_WITHOUT_PAD).filter { it.items[0] in ids }
        assertEquals(ids, found().map { it.items[0] }.toSet())
        assertTrue(found().all { it.sheet == first.path && it.itemSheets == listOf(first.path) })
        project.edit(project.top(), checkNotNull(first.sheet).id) { null }
        assertEquals(emptyList(), found())
    }

    @Test
    fun mapsOfPinsMustNameWhatIsThere() {
        val pins = listOf("1", "2", "3").map { LibraryPin(it, "", PinType.PASSIVE) }
        val footprint = LibraryId("F", "P")
        fun faults(joined: List<Set<String>> = emptyList(), vararg pads: Pair<String, String>): List<Check> {
            val symbol = LibrarySymbol(
                LibraryId("", "S"),
                items = pins,
                joinedPins = joined,
                footprints = listOf(AssociatedFootprint(footprint, "map")),
                pinMaps = listOf(PinMap("map", mapOf(*pads))),
            )
            val single = oneSheet(listOf(Symbol(Uuid.random(), symbol.id, at = Point.ZERO)), symbol)
            val checks = arrayOf(Check.PIN_MAP_UNKNOWN_PIN, Check.PIN_MAP_DUPLICATE_PAD, Check.PIN_MAP_UNKNOWN_PAD)
            return Checked(
                single.schematic,
                libraries = TestLibraries {
                    Lookup.Found(setOf("1", "2", "3"))
                },
            ).find(*checks).map { it.check }
        }
        assertEquals(emptyList(), faults(pads = arrayOf("1" to "2", "2" to "1")))
        assertEquals(
            listOf(Check.PIN_MAP_UNKNOWN_PIN),
            faults(pads = arrayOf("9" to "9", "3" to "3")).filter {
                it ==
                    Check.PIN_MAP_UNKNOWN_PIN
            },
        )
        assertEquals(listOf(Check.PIN_MAP_DUPLICATE_PAD), faults(pads = arrayOf("1" to "2")))
        assertEquals(emptyList(), faults(listOf(setOf("1", "2")), "1" to "2"))
        assertEquals(listOf(Check.PIN_MAP_UNKNOWN_PAD), faults(pads = arrayOf("1" to "[1,4]")))
    }

    private fun external(): LibrarySymbol {
        val library = readSymbolLibrary(kicadFile("qa/data/eeschema/libs/4xxx.kicad_sym"))
        return checkNotNull(library.symbols["4001"]).copy(id = LibraryId("Native", "4001"))
    }

    @Test
    fun copiesOfLibrarySymbolsAreComparedOnEverySheet() {
        val external = external()
        for ((source, check) in listOf(
            LibraryId("Nowhere", "S") to Check.LIBRARY_SYMBOL_MISSING,
            external.id to Check.LIBRARY_SYMBOL_DIFFERS,
        )) {
            val project = kicadProject("issue23840/BusAndVectors", TestLibraries(mapOf(external.id to external)))
            val places = project.places("LEDs.kicad_sch")
            val symbol = project.items<Symbol>(places[0])[0].copy(source = source, localName = null)
            project.edit(places[0], symbol.id) { symbol }
            project.set(places[0]) { it.copy(symbols = it.symbols + (symbol.libraryName to external.copy(keywords = "other"))) }
            val found = project.find(check).about(symbol.id)
            assertEquals(places.map { it.path }.toSet(), found.map { it.sheet }.toSet())
            for ((exclusion, count) in listOf(
                found[0].toExclusion() to 1,
                found[0].toExclusion().copy(sheet = null, itemSheets = emptyList()) to 2,
            )) {
                project.settings = project.settings.copy(exclusions = listOf(exclusion))
                assertEquals(count, project.find().about(symbol.id).count { it.isExcluded })
            }
            project.editLibrary(places[0], symbol) { external }
            if (check == Check.LIBRARY_SYMBOL_DIFFERS) assertEquals(emptyList(), project.find().about(symbol.id))
        }
    }

    @Test
    fun symbolsOfVariantsMustBeThereAndFit() {
        val external = external()
        val project = kicadProject("issue23840/BusAndVectors", TestLibraries(mapOf(external.id to external)))
        val places = project.places("LEDs.kicad_sch")
        val symbol = project.items<Symbol>(places[0])[0].copy(source = LibraryId("Embedded", "Base"), localName = null)
        val choices = mapOf(places[0].path to external.id, places[1].path to LibraryId("Native", "Missing"))
        project.edit(places[0], symbol.id) {
            symbol.copy(instances = symbol.instances.map { it.copy(variants = mapOf("v" to Variant(symbol = choices[it.path]))) })
        }
        project.set(places[0]) {
            it.copy(
                symbols = it.symbols + (symbol.libraryName to external.copy(unitCount = external.unitCount + 1)),
            )
        }
        val found = project.find(Check.VARIANT_SYMBOL_MISSING, Check.VARIANT_SYMBOL_DIFFERS)
        val texts = mapOf(
            places[0].path to
                "Variant 'v', alternate 'Native:4001': Candidate has ${external.unitCount} unit(s), base requires ${external.unitCount + 1}",
            places[1].path to "Variant 'v': symbol 'Native:Missing' not found in libraries",
        )
        assertEquals(texts, found.associate { it.sheet to it.text })
        project.settings = project.settings.copy(exclusions = found.map { it.toExclusion().copy(itemSheets = emptyList()) })
        assertTrue(project.find().all { it.isExcluded })
    }

    @Test
    fun nothingIsSaidOfALibraryThatIsNotHereWhereNotAllAre() {
        val external = external()
        for ((library, count) in listOf("Nowhere" to 0, external.id.library to 1)) {
            for ((isWhole, all) in listOf(true to 1, false to count)) {
                val away = LibraryId(library, "Gone")
                val libraries = TestLibraries(mapOf(external.id to external), isWhole) {
                    if (it.library == external.id.library) Lookup.NoItem else Lookup.NoLibrary
                }
                val project = kicadProject("issue23840/BusAndVectors", libraries)
                val place = project.places("LEDs.kicad_sch")[0]
                val symbol = project.items<Symbol>(place)[0]
                project.edit(place, symbol.id) {
                    symbol.copy(
                        source = away,
                        localName = null,
                        fields = symbol.fields.filter { it.kind != FieldKind.FOOTPRINT } +
                            field("Footprint", away.toString()).copy(kind = FieldKind.FOOTPRINT),
                        instances = symbol.instances.map {
                            it.copy(variants = mapOf("v" to Variant(symbol = LibraryId(library, "Other"))))
                        },
                    )
                }
                project.set(place) { it.copy(symbols = it.symbols + (away.toString() to external)) }
                for (check in listOf(Check.LIBRARY_SYMBOL_MISSING, Check.FOOTPRINT_MISSING, Check.VARIANT_SYMBOL_MISSING)) {
                    assertEquals(all, project.find(check).about(symbol.id).count { it.sheet == place.path }, "$check $library $isWhole")
                }
            }
        }
    }

    @Test
    fun aMovedFieldDoesNotMakeACopyDiffer() {
        val value = field("Value", "R").copy(kind = FieldKind.VALUE)
        val original = LibrarySymbol(LibraryId("", "R"), fields = listOf(value))
        val moved = original.copy(fields = listOf(value.copy(at = Point(0, 254000))))
        assertTrue(SymbolParity().isSame(original, moved))
        assertFalse(SymbolParity(hasFieldPositions = true).isSame(original, moved))
    }
}
