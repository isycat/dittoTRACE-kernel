package dittotrace.schematic.connectivity

import dittotrace.geometry.Point
import dittotrace.model.LibraryId
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.nets.NetClassFinder
import dittotrace.schematic.BusAlias
import dittotrace.schematic.Label
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.Line
import dittotrace.schematic.NoConnect
import dittotrace.schematic.PinType
import dittotrace.schematic.PlacedPin
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.SchematicTexts
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetFile
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolInstance
import dittotrace.schematic.TextOwner
import dittotrace.schematic.TopSheet
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ConnectivityTest {
    private fun id(text: String) = checkNotNull(Uuid.parse(text))

    private fun Schematic.labelled(text: String) = items<Label>().first { it.text == text }

    private fun Nets.nameOf(schematic: Schematic, item: SchematicItem) =
        schematic.hierarchy.places.firstNotNullOf { netOf(it.path, item.id) }.name

    private fun SchematicItem.moved(by: Point): SchematicItem = when (this) {
        is Line -> copy(start = start + by, end = end + by)
        is Label -> copy(at = at + by)
        is Symbol -> copy(at = at + by)
        is NoConnect -> copy(at = at + by)
        is Sheet -> copy(at = at + by, pins = pins.map { it.copy(at = it.at + by) })
        else -> this
    }

    @Test
    fun anEditJoinsAndPartsTheNetsOfAllSheetsThatShowAFile() {
        val edited = Edited(kicadSchematic("netlists/issue14818/issue14818"))
        val bridge = edited.schematic.items<Line>().single { it.id == id("af3971fe-9d70-4180-aec7-06849506172b") }
        val top = edited.schematic.hierarchy.places.first { it.parent == null }
        val pins = edited.schematic.hierarchy.places.filter { it.parent === top }.sortedBy { it.name }
            .flatMap { it.sheet?.pins.orEmpty().sortedBy { pin -> pin.name } }

        fun netCount() = pins.map { edited.nets.netOf(top.path, it.id)?.id }.distinct().size
        assertEquals(6, pins.size)
        assertEquals(1, netCount())
        val names = edited.nets.names
        edited.edit(bridge.id) { (it as Line).copy(end = it.end + Point(0, 12700)) }
        edited.checkNames()
        // The sheet's input and output are apart now, and only wires on the sheet above join one's output to the next's input.
        assertEquals(4, netCount())
        edited.edit(bridge.id) { bridge }
        edited.checkNames()
        assertEquals(names, edited.nets.names)
    }

    @Test
    fun aGlobalNameReachesOtherSheets() {
        val edited = Edited(kicadSchematic("netlists/issue14657/issue14657"))
        val bridge = edited.schematic.items<Line>().single { it.id == id("7e736d0c-601c-4f96-b4d2-138dfebf5932") }
        val others =
            listOf("24390c04-0f13-48b6-ae5a-ba48240c3289", "2c0a5cdb-9772-4ba5-a787-71f4817b1e17", "837954e7-e02c-47dc-b569-f7787b8dce47")

        fun names() = others.map { other ->
            edited.schematic.hierarchy.places.firstNotNullOf { edited.nets.netOf(it.path, id(other)) }.name
        }.distinct()
        assertEquals(listOf("GPIO1_14__46"), names())
        edited.edit(bridge.id) { bridge.copy(end = bridge.end - Point(12700, 0)) }
        assertEquals(listOf("REG_ENABLE"), names())
        edited.checkNames()
        edited.edit(bridge.id) { bridge }
        assertEquals(listOf("GPIO1_14__46"), names())
        edited.checkNames()
    }

    @Test
    fun aNetTakesTheClassesOfTheAreasItIsIn() {
        val edited = Edited(kicadSchematic("netlists/multinetclasses/multinetclasses"))
        val ids = listOf(
            "47160e4c-50a1-41c1-9f26-94bda63350fa",
            "f1308710-8c5c-4584-a706-b3735972840b",
            "20fe2096-2c56-4c5a-be18-dd8ed4e8c24b",
            "8598689f-ce4f-414f-a720-b8fa4ecb6b41",
            "17b6ce67-6699-41d5-a096-6714796adaa3",
        ).map(::id)

        fun classes() = checkNotNull(edited.nets["/NET_3"]).netClasses.toSet()
        val before = classes()
        assertTrue(before.containsAll(setOf("CLASS3", "CLASS4", "CLASS_COMPLETE")), "$before")
        edited.edit { if (it.id in ids) it.moved(Point(0, 508000)) else it }
        assertEquals(before - setOf("CLASS3", "CLASS4"), classes())
        edited.checkNames()
        edited.edit { if (it.id in ids) it.moved(Point(0, -508000)) else it }
        assertEquals(before, classes())
        edited.checkNames()
    }

    @Test
    fun aDirectiveLabelGivesItsClassToTheNetItIsOn() {
        val edited = Edited(kicadSchematic("netlists/multinetclasses/multinetclasses"))
        val directive = edited.schematic.items<Label>().single { it.id == id("20fe2096-2c56-4c5a-be18-dd8ed4e8c24b") }
        val target = edited.schematic.items<Label>().single { it.id == id("6145ae74-b637-4a72-a5de-ad08388fb892") }
        val source = edited.nets.nameOf(edited.schematic, directive)
        val other = edited.nets.nameOf(edited.schematic, target)
        assertNotEquals(source, other)
        edited.edit(directive.id) { directive.copy(at = target.at) }
        assertTrue("CLASS_COMPLETE" in checkNotNull(edited.nets[other]).netClasses)
        assertTrue("CLASS_COMPLETE" !in checkNotNull(edited.nets[source]).netClasses)
        edited.checkNames()
    }

    @Test
    fun anUnconnectedPinSaysSoInTheNameOfItsNet() {
        val edited = Edited(kicadSchematic("NoConnectPinsConnectedByLine"))
        val marker = edited.schematic.items<NoConnect>().first()

        fun name() = checkNotNull(edited.nets.netsOfPins(edited.schematic)["TP1.1"])
        assertTrue(name().startsWith("unconnected-("))
        edited.edit(marker.id) { it.moved(Point(100000, 100000)) }
        assertTrue(name().startsWith("Net-("))
        val excluded = edited.schematic.items<Symbol>().first {
            PlacedSymbol(edited.schematic.hierarchy.places[0], it).baseReference !=
                "TP1"
        }
        edited.edit(excluded.id) { excluded.copy(attributes = excluded.attributes.copy(isExcludedFromBoard = true)) }
        assertTrue(name().startsWith("Net-("))
        edited.edit(marker.id) { marker }
        assertTrue(name().startsWith("unconnected-("))
        edited.checkNames()
    }

    @Test
    fun labelsThatMeetShareTheBetterLocalName() {
        val edited = Edited(kicadSchematic("netlists/multinetclasses/multinetclasses"))
        val first = edited.schematic.labelled("NET_1")
        val second = edited.schematic.labelled("NET_2")
        edited.edit(second.id) { second.copy(at = first.at) }
        val path = edited.schematic.hierarchy.places[0].path
        assertEquals("NET_1", edited.nets.localName(path, first.id))
        assertEquals("NET_1", edited.nets.localName(path, second.id))
        assertEquals("/NET_1", edited.nets.netOf(path, second.id)?.name)
    }

    @Test
    fun aNewMemberOfAnAliasChangesItsBuses() {
        val edited = Edited(kicadSchematic("issue9673/issue9673"))
        assertEquals(listOf("/{FOO BAR HAM EGGS}"), edited.nets.sameBuses(checkNotNull(edited.nets["/{MIXED_BUS}"])))
        assertEquals(listOf("/{MIXED_BUS}"), edited.nets.sameBuses(checkNotNull(edited.nets["/{FOO BAR HAM EGGS}"])))
        assertEquals(emptyList(), edited.nets.sameBuses(checkNotNull(edited.nets["/FOO"])))
        val names = edited.nets.names
        val files = edited.schematic.files
        val aliases = edited.schematic.settings.busAliases ?: files.values.flatMap { it.busAliases }

        fun withAliases(all: List<BusAlias>) = edited.schematic.withSettings(edited.schematic.settings.copy(busAliases = all))
        edited.set(withAliases(aliases.map { if (it.name == "MIXED_BUS") it.copy(members = it.members + "SPAM") else it }))
        edited.checkNames()
        assertEquals(5, edited.nets["/{MIXED_BUS}"]?.members?.size)
        edited.set(withAliases(aliases))
        edited.checkNames()
        assertEquals(names, edited.nets.names)
        val same = edited.nets
        edited.set(edited.schematic.withSettings(edited.schematic.settings.copy()))
        assertTrue(edited.nets.changes.isEmpty)
        assertTrue(same.all === edited.nets.all)
    }

    @Test
    fun netsRunThroughBusesAcrossSheets() {
        val breakouts = kicadSchematic("issue15792/bustests").let { netsOf(it).netsOfPins(it) }
        assertEquals(breakouts["R1.1"], breakouts["R3.1"])
        assertEquals(breakouts["R1.2"], breakouts["R3.2"])
        assertNotEquals(breakouts["R1.1"], breakouts["R1.2"])

        val power = kicadSchematic("issue18119/issue18119").let { netsOf(it).netsOfPins(it) }
        assertEquals(power["J1.1"], power["#PWR01.1"])
        assertEquals(power["J2.1"], power["#PWR02.1"])
        assertEquals(power["J3.1"], power["R1.1"])
        assertEquals(power["J4.1"], power["#PWR02.1"])

        val points = kicadSchematic("issue17771/issue1771").let { netsOf(it).netsOfPins(it) }
        assertEquals(assertNotNull(points["TP101.1"]), points["TP401.1"])
        assertEquals(assertNotNull(points["TP102.1"]), points["TP402.1"])
    }

    @Test
    fun aMemberOfABusCanHaveAnotherNameOnASheet() {
        val schematic = kicadSchematic("issue18299/issue18299")
        val nets = netsOf(schematic)
        val label = schematic.hierarchy.places.filter { it.parent != null }.mapNotNull { place ->
            val item = schematic.fileAt(place)?.items?.items?.find { it is Label && it.text == "b" && it.kind == Label.Kind.LOCAL }
            item?.let { place.name to nets.netOf(place.path, it.id)?.id }
        }.toMap()
        assertEquals(assertNotNull(label["test1"]), label["test2"])
    }

    @Test
    fun netsThatMeetInABusTakeTheFirstName() {
        val schematic = kicadSchematic("issue18606/issue18606")
        assertEquals("/A0", netsOf(schematic).netsOfPins(schematic)["R201.1"])
    }

    @Test
    fun pinsOfSymbolsWithoutNumbersAreToldApartByTheirIds() {
        val schematic = kicadSchematic("issue25086_unannotated_pins")
        val nets = netsOf(schematic)
        val names = schematic.items<Line>().map { nets.nameOf(schematic, it) }
        assertEquals(2, names.toSet().size)
        for (name in names) assertTrue(Regex("Net-\\(TP\\?-[0-9a-f]{8}-Pad1\\)").matches(name), name)
        assertEquals(1, netsOf(kicadSchematic("issue18092/issue18092")).names.size)
    }

    @Test
    fun aLabelMakesABusOfItsWire() {
        val bus = wire(Point(0, 0), Point(50000, 0), Line.Kind.BUS)
        val label = label("test", Point(25000, 0))
        val edited = Edited(schematicOf(bus, label))
        val path = edited.schematic.hierarchy.places[0].path
        assertEquals(false, edited.nets.netOf(path, bus.id)?.isBus)
        edited.edit(label.id) { label.copy(content = label.content.copy(text = "test[0..7]")) }
        val net = assertNotNull(edited.nets.netOf(path, bus.id))
        assertTrue(net.isBus)
        assertEquals((0..7).map { "/test$it" }, net.members.map { edited.nets[it].name })
        edited.checkNames()
    }

    @Test
    fun theLabelWithMoreNetsNamesABus() {
        val bus = wire(Point(0, 0), Point(50000, 0), Line.Kind.BUS)
        val schematic = schematicOf(bus, label("BUS{B}", Point(10000, 0)), label("BUS{Z B}", Point(40000, 0)))
        val nets = netsOf(schematic)
        val net = assertNotNull(nets.netOf(schematic.hierarchy.places[0].path, bus.id))
        assertEquals("/BUS{Z B}", net.name)
        assertEquals(listOf("/BUS.Z", "/BUS.B"), net.members.map { nets[it].name })
    }

    @Test
    fun aNetKeepsItsIdAndNumberWhileOthersCome() {
        val top = Point(0, 0)
        val schematic = schematicOf(
            wire(top, Point(50000, 0), Line.Kind.BUS),
            label("D[0..1]", top),
            wire(Point(0, 90000), Point(50000, 90000), Line.Kind.BUS),
            label("D[0..3]", Point(0, 90000)),
        )
        val edited = Edited(schematic)
        assertEquals(setOf("/D[0..3]", "/D[0..1]_1", "/D0", "/D1", "/D2", "/D3").size, edited.nets.names.size)
        val shared = assertNotNull(edited.nets["/D0"])
        assertEquals(2, shared.buses.size)
        edited.add("a", label("D0", Point(200000, 0)))
        assertEquals(shared.id, edited.nets["/D0"]?.id)
        assertEquals(1, edited.nets["/D0"]?.subnets?.size)
        edited.check()
    }

    @Test
    fun anEditCostsNoMoreThanWhatItTouches() {
        val edited = Edited(kicadSchematic("netlists/video/video"))
        val work = edited.connectivity.work
        val sheets = work.readSheets
        val wired = work.wiredSheets
        val joined = work.joinedNets
        val label = edited.schematic.items<Label>().first { it.kind == Label.Kind.LOCAL && '[' !in it.text }
        edited.edit(label.id) { label.copy(content = label.content.copy(text = "OTHER_NAME")) }
        assertEquals(1, work.wiredSheets - wired)
        assertEquals(1, work.readSheets - sheets)
        assertTrue(work.joinedNets - joined <= 4, "${work.joinedNets - joined} nets")
        edited.check()
    }

    @Test
    fun manyEditsGiveTheNetsOfAFreshStart() {
        val names =
            listOf(
                "netlists/hierarchy_aliases/hierarchy_aliases",
                "netlists/complex_hierarchy/complex_hierarchy",
                "issue18606/issue18606",
            )
        for (name in names) {
            val random = Random(name.length)
            val edited = Edited(kicadSchematic(name))
            val gone = mutableListOf<Pair<String, SchematicItem>>()
            repeat(EDITS) { step ->
                val (path, file) = edited.schematic.files.entries.random(random)
                val item = file.items.items.random(random)
                val texts = edited.schematic.items<Label>().map { it.content }
                when (random.nextInt(5)) {
                    0 -> edited.edit(item.id) { null }.also { if (item !is Sheet) gone += path to item }
                    1 -> gone.removeLastOrNull()?.let { (from, back) -> edited.add(from, back) }
                    2 -> edited.edit { if (it is Label && it.id == item.id) it.copy(content = texts.random(random)) else it }
                    else -> edited.edit(item.id) { it.moved(Point(random.nextInt(-2, 3) * GRID, random.nextInt(-2, 3) * GRID)) }
                }
                edited.check("$name after ${step + 1} edits")
            }
        }
    }

    @Test
    fun textsAskForNets() {
        val schematic = kicadSchematic("netlists/multinetclasses/multinetclasses")
        val nets = netsOf(schematic)
        val symbols = PlacedSymbols(schematic)
        val classes = schematic.settings.netClasses
        val facts = nets.facts(NetClassFinder(nets.withLabelClasses(classes)))
        val texts = SchematicTexts(symbols, StoppedClock, facts)
        val part = symbols.all.single { symbols.reference(it) == "R8" }
        assertEquals(
            "/NET_2 NET_2 CLASS_COMPLETE",
            texts.shown("\${NET_NAME(1)} \${SHORT_NET_NAME(1)} \${NET_CLASS(1)}", TextOwner.OfSymbol(part)),
        )
        val label = schematic.labelled("NET_2")
        assertEquals("CLASS_COMPLETE", facts.classOf(part.place, label.id)?.name)
        assertEquals("/NET_2 NET_2", texts.shown("\${NET_NAME} \${SHORT_NET_NAME}", TextOwner.OfLabel(part.place, label)))
    }

    /** A schematic with one symbol of one pin, whose library symbol changes. */
    private fun onePin(pin: LibraryPin): Schematic {
        val id = LibraryId("L", "S")
        val top = SheetFile(Uuid(1, 1))
        val symbol = Symbol(
            Uuid(1, 2),
            id,
            at = Point.ZERO,
            pins = listOf(PlacedPin(pin.number, Uuid(1, 3))),
            instances = listOf(SymbolInstance(UuidPath(listOf(top.id)), "U1")),
        )
        val file = top.copy(symbols = mapOf("$id" to LibrarySymbol(id, items = listOf(pin))), items = Table.of(listOf(symbol)))
        return Schematic(mapOf("main.kicad_sch" to file), listOf(TopSheet(top.id, "main.kicad_sch")))
    }

    @Test
    fun netsFollowTheTypeAndVisibilityOfPins() {
        val power = LibraryPin("1", "VCC", PinType.POWER_INPUT)
        val hidden = power.copy(isVisible = false)
        val input = power.copy(type = PinType.INPUT)
        val edited = Edited(onePin(input))
        fun names(pin: LibraryPin) = edited.set(onePin(pin)).also { edited.checkNames("$pin") }.names
        val plain = names(power)
        assertEquals(setOf("VCC"), names(hidden).filter { it.isNotEmpty() }.toSet())
        assertEquals(plain, names(power))
        assertEquals(names(input), names(input.copy(isVisible = false)))
        assertEquals(setOf("VCC"), names(hidden).filter { it.isNotEmpty() }.toSet())
        assertNotEquals(names(hidden), names(input))
    }

    @Test
    fun sheetPinCommitMatchesFullRebuild() {
        for ((name, text) in listOf("issue9673/issue9673" to "INT", "netlists/hierarchy_aliases/hierarchy_aliases" to "{ALIAS2}")) {
            val project = kicadSchematic(name)
            val sheet = project.items<Sheet>().distinctBy { it.id }.single { sheet -> sheet.pins.any { it.name == text } }
            val pin = sheet.pins.single { it.name == text }
            val other = pin.copy(content = pin.content.copy(text = "UNMATCHED_PORT"))
            val changes = listOf(
                sheet.copy(pins = sheet.pins.map { if (it === pin) other else it }),
                sheet.moved(Point(100000, 100000)),
                sheet.copy(pins = sheet.pins + pin.copy(id = Uuid.random())),
            )
            val edited = Edited(project)
            val names = edited.nets.names
            for (change in changes) {
                edited.edit(sheet.id) { change }
                edited.checkNames(name)
                edited.edit(sheet.id) { sheet }
                edited.checkNames(name)
                assertEquals(names, edited.nets.names)
            }
        }
    }

    private companion object {
        const val EDITS = 60
        const val GRID = 12700
    }
}
