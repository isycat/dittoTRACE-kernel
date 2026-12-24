package dittotrace.schematic.checks

import dittotrace.geometry.Point
import dittotrace.model.LibraryId
import dittotrace.model.Severity
import dittotrace.model.Uuid
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Label
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.Line
import dittotrace.schematic.NoConnect
import dittotrace.schematic.PinType
import dittotrace.schematic.PowerScope
import dittotrace.schematic.Sheet
import dittotrace.schematic.Symbol
import dittotrace.schematic.files.readSchematicFile
import dittotrace.testkit.kicadFile
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What KiCad's own tests expect of the schematics they check. */
class KicadChecksTest {
    /** Counts the errors and warnings about wiring, with the [ignored] checks off and the [raised] ones on as errors. */
    private fun wiringFaults(name: String, ignored: Set<Check> = emptySet(), raised: Set<Check> = emptySet()): Int {
        val project = kicadProject(name)
        val severities = Check.entries.associateWith {
            when {
                it in raised -> Severity.ERROR
                it in ignored || it !in WIRING_CHECKS -> Severity.IGNORED
                else -> project.settings.severityOf(it)
            }
        }
        project.settings = project.settings.copy(severities = severities)
        return project.find().count { !it.isExcluded }
    }

    private fun checkCounts(expected: Map<String, Int>, ignored: Set<Check> = emptySet(), raised: Set<Check> = emptySet()) =
        assertEquals(expected, expected.mapValues { (name, _) -> wiringFaults(name, ignored, raised) })

    @Test
    fun faultsOfWiringAreAsManyAsInKicad() = checkCounts(
        mapOf(
            "issue10926_1" to 3,
            "issue12814" to 0,
            "ERC_dynamic_power_symbol_test" to 2,
            "erc_pin_not_connected_basic" to 2,
            "issue7203" to 4,
            "issue11926" to 2,
            "issue10430" to 8,
            "erc_directive_label_not_connected" to 1,
            "issue23346/issue23346" to 1,
            "issue24449/BusHierLabels" to 0,
            "issue6588" to 3,
            "erc_multiple_pin_to_pin" to 2,
            "NoConnectOnPin" to 0,
            "NoConnectOnLine" to 0,
            "NoConnectOnLineWithLabel" to 1,
            "NoConnectOnLineWithGlobalLabel" to 1,
            "NoConnectOnLineWithHierarchicalLabel" to 3,
            "NoConnectPinsConnectedByLine" to 1,
            "NoConnectPinsConnectedByLabel" to 1,
            "issue24201/issue24201" to 0,
            "issue24201_label/issue24201" to 1,
        ),
    )

    @Test
    fun faultsOfGlobalLabelsAreAsManyAsInKicad() {
        checkCounts(mapOf("issue9367" to 13), setOf(Check.WIRE_END_LOOSE))
        checkCounts(
            mapOf("issue13212" to 3, "erc_label_test" to 7),
            setOf(Check.LABEL_OF_ONE_PIN, Check.WIRE_END_LOOSE),
            setOf(Check.SINGLE_GLOBAL_LABEL),
        )
    }

    private fun count(name: String, vararg checks: Check) = kicadProject(name).find(*checks).size

    @Test
    fun faultsOfOneKindAreAsManyAsInKicad() {
        val expected = mapOf(
            Check.PIN_NOT_CONNECTED to mapOf("NoConnectOnPin" to 0, "issue6588" to 1, "netlists/multinetclasses/multinetclasses" to 12),
            Check.LABEL_LOOSE to mapOf("erc_directive_label_not_connected" to 1, "issue22854/test" to 0),
            Check.SINGLE_GLOBAL_LABEL to mapOf("issue13212" to 3, "erc_label_test" to 4, "issue23840/BusAndVectors" to 2),
            Check.GROUND_PIN_NOT_GROUND to mapOf(
                "ground_pin_test_error" to 1,
                "ground_pin_test_mixed" to 1,
                "ground_pin_test_ok" to 0,
                "ground_pin_test_no_ground_net" to 0,
                "ground_pin_test_earth" to 0,
            ),
            Check.FOUR_WAY_JUNCTION to mapOf("issue17870" to 6),
            Check.LABEL_ON_MANY_WIRES to mapOf("issue18346" to 0),
            Check.WIRE_END_LOOSE to mapOf("erc_wire_endpoints" to 4),
            Check.LOCAL_AND_GLOBAL_LABEL to mapOf("same_local_global_label" to 1, "same_local_global_power" to 0),
            Check.LOCAL_AND_GLOBAL_POWER to mapOf("same_local_global_power" to 2),
            Check.FOOTPRINT_FILTERED to mapOf("issue24037/issue24037" to 1),
        )
        assertEquals(expected, expected.mapValues { (check, names) -> names.mapValues { (name, _) -> count(name, check) } })
        val similar = arrayOf(Check.SIMILAR_LABELS, Check.SIMILAR_POWER, Check.SIMILAR_LABEL_AND_POWER)
        assertEquals(listOf(3, 3), listOf(count("issue16897", *similar), count("similar_labels", *similar)))
        assertEquals(8, count("unconnected_bus_entry_qa", Check.WIRE_END_LOOSE, Check.WIRES_LOOSE, Check.OFF_GRID))
        assertTrue(kicadProject("ground_pin_test_error").find().any { it.text == "Pin GND not connected to ground net" })
    }

    @Test
    fun faultsAreShownWhereTheyAre() {
        val project = kicadProject("netlists/multinetclasses/multinetclasses")
        assertTrue(project.find(Check.PIN_NOT_CONNECTED).any { it.at == Point(774700, 1219200) })
        assertTrue(project.find(Check.LABEL_OF_ONE_PIN).any { it.at == Point(1219200, 774700) })
    }

    @Test
    fun aMemberOfABusIsLooseThatHasNoPinsOnItsSheet() {
        assertEquals(5, count("issue19646/issue19646", Check.LABEL_LOOSE))
    }

    @Test
    fun aMissingDriverIsShownAtAPowerInput() {
        val project = kicadProject("issue24328/issue24328")
        val found = project.find(Check.POWER_NOT_DRIVEN)
        assertTrue(found.isNotEmpty())
        val pins = project.schematic.hierarchy.places.flatMap { project.items<Symbol>(it).map { symbol -> it to symbol } }
            .flatMap { (place, symbol) ->
                val types = checkNotNull(project.file(place).librarySymbol(symbol)).pins.associate { it.number to it.type }
                symbol.pins.map { it.id to types[it.number] }
            }.toMap()
        assertTrue(found.all { pins[it.items[0]] == PinType.POWER_INPUT })
    }

    @Test
    fun aFlagKeepsAnInputFromNeedingADriver() {
        val project = kicadProject("NoConnectOnLine")
        val top = project.schematic.hierarchy.places[0]
        val symbol = project.items<Symbol>(top).single()
        project.editLibrary(top, symbol) {
            it.copy(items = it.items.map { item -> if (item is LibraryPin) item.copy(type = PinType.INPUT) else item })
        }
        val checks = arrayOf(Check.PIN_NOT_DRIVEN, Check.POWER_NOT_DRIVEN, Check.PIN_CONFLICT)
        assertEquals(emptyList(), project.find(*checks))
        project.edit(top) { it.takeIf { item -> item !is NoConnect } }
        assertEquals(listOf(Check.PIN_NOT_DRIVEN), project.find(*checks).map { it.check })
    }

    @Test
    fun onlyAnotherKindOfPinIsWrongAtAPinThatIsNotToBeConnected() {
        fun found(vararg types: List<PinType>): Int {
            val libraries = types.mapIndexed { i, all ->
                LibrarySymbol(LibraryId("", "S$i"), items = all.mapIndexed { n, type -> LibraryPin("${n + 1}", "", type) })
            }
            val symbols = libraries.map { Symbol(Uuid.random(), it.id, at = Point(25400, 25400)) }
            val sheet = oneSheet(symbols, *libraries.toTypedArray())
            return sheet.find(Check.NO_CONNECT_CONNECTED, Check.PIN_CONFLICT, Check.PIN_CONFLICT_WARNING).size
        }
        val open = PinType.NO_CONNECT
        assertEquals(0, found(listOf(open), listOf(open)))
        assertEquals(0, found(listOf(open, open)))
        assertTrue(found(listOf(open), listOf(PinType.PASSIVE)) > 0)
    }

    @Test
    fun aFlagOnNothingIsFound() {
        val project = kicadProject("NoConnectOnPin")
        for (place in project.schematic.hierarchy.places) {
            project.edit(place) { if (it is NoConnect) it.copy(at = it.at + Point(10000000, 10000000)) else it }
        }
        assertEquals(1, project.find(Check.NO_CONNECT_LOOSE, Check.NO_CONNECT_CONNECTED).size)
    }

    @Test
    fun pinsOfOneNumberMustBeOnOneNetUnlessTheyAreJoined() {
        val project = kicadProject("ground_pin_test_error")
        val top = project.schematic.hierarchy.places[0]
        val symbol = project.items<Symbol>(top).first { it.instance(top.path)?.reference == "U1" }
        val (first, second) = symbol.pins
        project.edit(top, symbol.id) { symbol.copy(pins = listOf(first, second.copy(number = first.number))) }
        for (isJoined in listOf(false, true)) {
            project.editLibrary(top, symbol) {
                val items = it.items.map { item -> if (item is LibraryPin) item.copy(number = first.number) else item }
                it.copy(items = items, joinsPinsOfOneNumber = isJoined)
            }
            assertEquals(if (isJoined) 0 else 1, project.find(Check.DUPLICATE_PINS).size)
        }
    }

    @Test
    fun aPinThatUnitsShareMustBeOnOneNet() {
        val found = kicadProject("issue1768/issue1768").find(Check.UNIT_NETS_DIFFER)
        assertTrue(found.isNotEmpty())
        assertTrue(found.all { it.items.size == 2 && "Pin 2 is connected to both" in it.text })
    }

    @Test
    fun aUnitThatIsThereTwiceDoesNotHideThoseThatAreMissing() {
        val project = kicadProject("issue1768/issue1768")
        val top = project.schematic.hierarchy.places[0]
        val symbols = project.items<Symbol>(top).filter { checkNotNull(project.file(top).librarySymbol(it)).unitCount > 1 }
        for (symbol in symbols) project.edit(top, symbol.id) { symbol.numbered(top.path, "X1", 1) }
        assertEquals(1, project.find(Check.MISSING_UNIT).size)
    }

    @Test
    fun footprintsOfUnitsAreComparedOnEverySheet() {
        val project = kicadProject("issue23840/BusAndVectors")
        val source = kicadProject("issue1768/issue1768")
        val top = project.schematic.hierarchy.places[0]
        val places = project.places("LEDs.kicad_sch")
        val sourceTop = source.schematic.hierarchy.places[0]
        val library = source.file(sourceTop)
        val units = source.items<Symbol>(sourceTop).filter { checkNotNull(library.librarySymbol(it)).unitCount > 1 }
        val first = units.first { it.unit == 1 }.copy(id = Uuid.random())
            .numbered(top.path, "X9", 1).withText(FieldKind.FOOTPRINT, "A:First")
        val plain = units.first { it.unit == 2 }.copy(id = Uuid.random()).withText(FieldKind.FOOTPRINT, "A:Second")
        val second = places.fold(plain) { symbol, place -> symbol.numbered(place.path, "X9", 2) }
        for ((place, symbol) in listOf(top to first, places[0] to second)) {
            project.set(place) { it.copy(symbols = it.symbols + (symbol.libraryName to checkNotNull(library.librarySymbol(symbol)))) }
            project.add(place, symbol)
        }
        val found = project.find(Check.UNIT_FOOTPRINTS_DIFFER).filter { it.items == listOf(first.id, second.id) }
        assertEquals(places.map { it.path }.toSet(), found.map { it.sheet }.toSet())
        assertTrue(found.all { it.at == second.at && it.itemSheets == listOf(top.path, it.sheet) })
        project.settings = project.settings.copy(exclusions = listOf(found[0].toExclusion("kept")))
        assertEquals(
            listOf("kept", null),
            found.map { old ->
                project.find().single { it.sheet == old.sheet && it.items == old.items }.exclusion?.comment
            },
        )
        project.settings = project.settings.copy(exclusions = listOf(found[0].toExclusion().copy(sheet = null, itemSheets = emptyList())))
        assertEquals(2, project.find().count { it.isExcluded })
    }

    @Test
    fun similarNamesOnSheetsOfOneFileAreComparedInTheOrderOfTheirPaths() {
        val project = kicadProject("issue9673/issue9673")
        val top = project.schematic.hierarchy.places[0]
        val (parent, target) = project.items<Sheet>(top).sortedBy { it.id }
            .map { checkNotNull(project.schematic.hierarchy[top.path + it.id]) }
        val sheet = checkNotNull(target.sheet)
        project.add(parent, sheet.copy(id = Uuid.random(), pins = sheet.pins.map { it.copy(id = Uuid.random()) }))
        val paths = project.schematic.hierarchy.places.filter { it.file == target.file }.map { it.path }.sorted()
        assertEquals(2, paths.size)
        val far = Point(9000000, 9000000)
        val local = label("DEPTH", far)
        val global = label("DEPTH", far + Point(100000, 0), Label.Kind.GLOBAL)
        val lower = label("depth", far + Point(200000, 0), Label.Kind.GLOBAL)
        project.add(target, local, global, lower)
        val same = project.find(Check.LOCAL_AND_GLOBAL_LABEL).filter { it.items == listOf(global.id, local.id) }
        assertEquals(listOf(listOf(paths[0], paths[0])), same.map { it.itemSheets })
        val ids = setOf(local.id, global.id, lower.id)
        val similar = project.find(Check.SIMILAR_LABELS).filter { ids.containsAll(it.items) }
        val (near, across) = similar.partition { it.itemSheets[0] == it.itemSheets[1] }
        assertEquals(4 to 4, near.size to across.size)
        assertEquals(setOf(paths.sortedBy { it.toString() }), across.map { it.itemSheets }.toSet())
    }

    @Test
    fun aDuplicateReferenceIsFound() {
        val project = kicadProject("issue13212")
        val (first, second) = project.schematic.hierarchy.places.flatMap { place -> project.items<Symbol>(place).map { place to it } }
            .filter { (place, it) -> project.file(place).librarySymbol(it)?.isPower == false }
        val reference = checkNotNull(first.second.instance(first.first.path)).reference
        project.edit(second.first, second.second.id) { second.second.numbered(second.first.path, reference) }
        assertTrue(project.find(Check.DUPLICATE_REFERENCE).any { !it.isOfOnePlace })
    }

    @Test
    fun aSymbolCanBeReplacedInsideARuleArea() {
        val project = kicadProject("issue22854/test")
        val before = project.find()
        val top = project.schematic.hierarchy.places[0]
        val symbol = project.items<Symbol>(top)[0]
        project.edit(top, symbol.id) { null }
        project.find()
        project.add(top, symbol)
        assertEquals(before, project.find())
    }

    @Test
    fun emptyLabelsAreFound() {
        val line = wire(Point.ZERO, Point(500000, 0))
        fun found(vararg labels: Label) = oneSheet(listOf(line, *labels)).find(Check.EMPTY_LABEL).size
        assertEquals(1, found(label("PCIe_CLK_N", Point(100000, 0)), label("", Point(300000, 0))))
        val blank = arrayOf(
            label(" ", Point(100000, 0)),
            label("", Point(300000, 0), Label.Kind.GLOBAL),
            label("", Point(400000, 0), Label.Kind.HIERARCHICAL),
        )
        assertEquals(3, found(*blank))
        val valid = arrayOf(
            label("PCIe_CLK_N", Point(100000, 0)),
            label("VBUS", Point(300000, 0), Label.Kind.GLOBAL),
            label("", Point(400000, 0), Label.Kind.DIRECTIVE),
        )
        assertEquals(0, found(*valid))
    }

    @Test
    fun powerSymbolsWithoutAValueAreFound() {
        fun found(scope: PowerScope?, value: String) = testPart("+3V3", value, scope).find(Check.EMPTY_POWER_VALUE).size
        assertEquals(1, found(PowerScope.GLOBAL, ""))
        assertEquals(1, found(PowerScope.LOCAL, ""))
        assertEquals(1, found(PowerScope.GLOBAL, "   "))
        assertEquals(0, found(PowerScope.GLOBAL, "+3V3"))
        assertEquals(0, found(PowerScope.GLOBAL, "GND"))
        assertEquals(0, found(null, ""))
    }

    @Test
    fun aWireAtAHiddenPowerPinIsFound() {
        val project = kicadProject("netlists/legacy_power/legacy_power")
        val top = project.schematic.hierarchy.places[0]
        val (symbol, pin) = project.items<Symbol>(top).firstNotNullOf { symbol ->
            val drawn = checkNotNull(project.file(top).librarySymbol(symbol))
            val pin = drawn.pins.find { !it.isVisible && it.type == PinType.POWER_INPUT }
            if (drawn.isPower || pin == null) null else symbol to pin
        }
        val moved = symbol.copy(at = Point(9000000, 9000000))
        val at = moved.placed(pin.at)
        project.edit(top, symbol.id) { moved }
        project.add(top, wire(at, at + Point(100000, 0)))
        val id = symbol.pins.first { it.number == pin.number }.id
        assertEquals(listOf(at), project.find(Check.WIRED_HIDDEN_POWER).filter { it.items == listOf(id) }.map { it.at })
        assertEquals(emptyList(), project.find(Check.OFF_GRID).filter { it.check == Check.WIRED_HIDDEN_POWER })
    }

    @Test
    fun busesAndNetsMustNotMeet() {
        val vector = "ERC_BUS[0..1]"
        fun faults(text: String, vararg others: String): List<Violation> {
            val project = kicadProject("issue23840/BusAndVectors")
            val places = project.places("LEDs.kicad_sch")
            val at = Point(9000000, 9000000)
            val named = label(text, at)
            val items = others.map {
                when (it) {
                    "wire" -> wire(at - Point(12700, 0), at + Point(12700, 0))
                    "bus" -> wire(at - Point(12700, 0), at + Point(12700, 0), Line.Kind.BUS)
                    else -> label(it, at)
                }
            }
            project.add(places[0], named, *items.toTypedArray())
            val ids = items.mapTo(mutableSetOf(named.id)) { it.id }
            val found = project.find(Check.BUS_WIRED_TO_NET).filter { it.items[0] in ids }
            assertTrue(found.all { it.itemSheets.isEmpty() })
            return found
        }
        assertEquals(1, faults("ERC_SIGNAL", vector).size)
        assertEquals(1, faults(vector, "wire").size)
        assertEquals(1, faults("ERC_SIGNAL", "bus").size)
        assertEquals(0, faults("ERC_SIGNAL", "wire").size)
        assertEquals(0, faults(vector, "bus").size)
        assertEquals(1, faults("ERC_SIGNAL", "bus", vector).size)
    }

    /** The project without the dot that reading it adds, as older versions took it for granted. */
    private fun crossedWires() = kicadProject("issue18346").apply {
        val path = schematic.files.keys.single()
        schematic = schematic.withFile(path, readSchematicFile(kicadFile(path)).sheet)
    }

    @Test
    fun labelWhereWiresCrossIsOnBoth() {
        assertEquals(1, crossedWires().find(Check.LABEL_ON_MANY_WIRES).size)
    }

    @Test
    fun exclusionsFitWhateverItemOfAFaultIsNamedFirst() {
        for ((project, check) in listOf(
            kicadProject("issue17870") to Check.FOUR_WAY_JUNCTION,
            crossedWires() to Check.LABEL_ON_MANY_WIRES,
        )) {
            val exclusions = project.find(check).map { it.copy(items = it.items.reversed()).toExclusion("kept") }
            project.settings = project.settings.copy(exclusions = exclusions)
            assertTrue(project.find().all { it.exclusion?.comment == "kept" })
        }
        val project = kicadProject("issue6588")
        val found = project.find(Check.PIN_NOT_CONNECTED).single()
        val place = checkNotNull(project.schematic.hierarchy[found.sheet])
        val other = project.items<Symbol>(place).flatMap { it.pins }.first { it.id != found.items[0] }
        project.settings = project.settings.copy(exclusions = listOf(found.toExclusion().copy(items = listOf(other.id))))
        assertTrue(project.find().single().isExcluded)
    }

    @Test
    fun anExcludedFaultIsStillThere() {
        val project = kicadProject("issue10430")
        val before = project.find()
        val index = before.indexOfFirst { !it.isExcluded }
        val settings = project.settings
        project.settings = settings.copy(exclusions = settings.exclusions + before[index].toExclusion())
        val after = project.find()
        assertEquals(before.size, after.size)
        assertEquals(before.count { it.isExcluded } + 1, after.count { it.isExcluded })
        project.settings = settings
        assertEquals(before, project.find())
        assertContains(before.map { it.isExcluded }, false)
    }
}

/** One symbol of one hidden power input, which is a power symbol where [scope] says how far it reaches. */
private fun testPart(name: String, value: String, scope: PowerScope?): Checked {
    val library = LibrarySymbol(
        LibraryId("", name),
        items = listOf(LibraryPin("1", name, PinType.POWER_INPUT, isVisible = false)),
        power = scope,
    )
    val fields = listOf(FieldKind.REFERENCE to "#PWR1", FieldKind.VALUE to value).map { (kind, text) ->
        Field(kind, checkNotNull(kind.fixedName), styled(text))
    }
    return oneSheet(listOf(Symbol(Uuid.random(), library.id, at = Point.ZERO, fields = fields)), library)
}
