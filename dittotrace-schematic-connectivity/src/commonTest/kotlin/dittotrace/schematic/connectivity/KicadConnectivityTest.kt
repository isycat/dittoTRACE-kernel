package dittotrace.schematic.connectivity

import dittotrace.drawing.Color
import dittotrace.geometry.Point
import dittotrace.geometry.contains
import dittotrace.model.Uuid
import dittotrace.nets.NetClassFinder
import dittotrace.schematic.Label
import dittotrace.schematic.Line
import dittotrace.schematic.PowerScope
import dittotrace.schematic.Schematic
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Schematics that KiCad once got wrong. */
class KicadConnectivityTest {
    private fun pinsOf(name: String) = kicadSchematic(name).let { netsOf(it).netsOfPins(it) }

    private fun finder(schematic: Schematic) = NetClassFinder(netsOf(schematic).withLabelClasses(schematic.settings.netClasses))

    /** [schematic] with its top sheet once more. */
    private fun twice(schematic: Schematic): Schematic =
        schematic.withTops(schematic.tops + schematic.tops[0].copy(id = Uuid.random(), name = "Second"))

    @Test
    fun namesHigherInTheHierarchyWin() {
        val nets = pinsOf("hierarchy_driver_ranking/hierarchy_driver_ranking")
        val expected = mapOf(
            "EXT_RST" to listOf("R1", "R11", "R21"),
            "+5V" to listOf("R2", "R12"),
            "VBUS" to listOf("R3", "R13", "R22"),
            "ZZZ_SHALLOW" to listOf("R4", "R31", "R41"),
        )
        for ((net, parts) in expected) for (part in parts) assertEquals(net, nets["$part.1"], part)
    }

    @Test
    fun aGlobalLabelMovesOneSheetToItsNet() {
        val edited = Edited(kicadSchematic("issue16836/issue16836"))

        fun sheets() = checkNotNull(edited.nets["+12V"]).subnets.map { it.place.path }.toSet()
        val before = sheets()
        assertTrue(before.size > 1)
        val (path, label) = edited.schematic.files.entries.firstNotNullOf { (path, file) ->
            file.items.items.find { it is Label && it.text == "local_label_on_page7" }?.let { path to it as Label }
        }
        edited.add(path, label("+12V", label.at, Label.Kind.GLOBAL))
        assertTrue(sheets().containsAll(before))
        assertEquals(1, edited.nets.names.count { it == "+12V" })
        edited.checkNames()
    }

    @Test
    fun oneItemAfterAnotherIsTakenAwayAndPutBack() {
        val edited = Edited(kicadSchematic("issue7203"))
        val names = edited.nets.names
        for (item in edited.schematic.files.values.single().items.items) {
            if (item !is Line && item !is Label) continue
            edited.edit(item.id) { null }
            edited.edit(item.id) { it }
        }
        edited.check()
        assertTrue(edited.nets.names.size <= names.size + 1)
    }

    @Test
    fun aDirectiveLabelMayStandWhereALabelStands() {
        val schematic = kicadSchematic("issue19951/issue19951")
        val nets = netsOf(schematic)
        val path = schematic.hierarchy.places[0].path
        val wires = schematic.items<Line>().filter { it.kind == Line.Kind.WIRE }
        for (text in listOf("local_label01", "local_label02")) {
            val label = schematic.items<Label>().single { it.text == text }
            val wire = wires.first { dittotrace.geometry.Segment(it.start, it.end).contains(label.at) }
            assertEquals("/$text", nets.netOf(path, wire.id)?.name)
            assertEquals("/$text", nets.netOf(path, label.id)?.name)
        }
        assertEquals("netclass_2", finder(schematic)["/local_label02"].classes.first().name)
    }

    @Test
    fun labelsOfABusBetweenTwoSheetsAreInTheBusesOfBoth() {
        val schematic = kicadSchematic("issue21798/issue21798")
        val nets = netsOf(schematic)
        val top = schematic.hierarchy.places[0]
        val labels = checkNotNull(
            schematic.fileAt(top),
        ).items.items.filterIsInstance<Label>().filter { it.text == "D0" || it.text == "D1" }
        assertTrue(labels.isNotEmpty())
        val buses = labels.map { assertNotNull(nets.netOf(top.path, it.id)).buses }
        assertTrue(buses.all { it.isNotEmpty() })
        assertEquals(2, buses.flatMap { it.toList() }.toSet().size)
    }

    @Test
    fun aHierarchicalLabelBringsItsSheetToAGlobalNet() {
        val nets = pinsOf("issue22694/issue22694")
        assertEquals(assertNotNull(nets["J2.2"]), nets["J3.1"])
        assertNotEquals(nets["J2.1"], nets["J2.2"])
        for (pin in 3..6) assertEquals(nets["J2.2"], nets["J2.$pin"])
    }

    @Test
    fun localPowerStaysOnItsSheet() {
        val schematic = kicadSchematic("issue22938/issue22938")
        val nets = netsOf(schematic)
        val local = nets.all.items.filter { net ->
            net.subnets.any { subnet ->
                val wiring = checkNotNull(nets.sheet(subnet.place.path)).wiring
                val island = wiring.islands[checkNotNull(nets.sheet(subnet.place.path)).subnetOf(subnet.id.id)]
                island.members.any { wiring.items[it].pin?.power == PowerScope.LOCAL }
            }
        }
        assertTrue(local.filter { it.name.endsWith("+48V") }.size > 1)
    }

    @Test
    fun aChainOfGlobalLabelsIsOneNet() {
        val nets = pinsOf("issue23719/issue23719")
        val ends = nets.filterKeys { it.startsWith("J1.") }.values.filter { !it.startsWith("unconnected-") }
        assertTrue(ends.size >= 2)
        assertEquals(setOf(assertNotNull(nets["TP1.1"])), ends.toSet())
    }

    @Test
    fun aGroupMeetsAVectorMemberByMember() {
        val nets = pinsOf("issue23840/BusAndVectors")
        val expected = listOf(7, 8, 1, 2, 3, 4, 5, 6)
        expected.forEachIndexed { i, number -> assertEquals("CON_B_$number", nets["R${i + 9}.1"]) }
    }

    @Test
    fun netsOfBusesTakeTheClassesOfPatterns() {
        val adi = finder(kicadSchematic("netlists/issue24220/issue24220"))
        for (net in listOf("/AD.1", "/AD.2")) assertTrue(adi[net].name.startsWith("ADI"))

        val buses = finder(kicadSchematic("netlists/issue16915/issue16915"))
        for (i in 0..7) {
            assertEquals("Input", buses["/IN$i"].name)
            assertEquals("Output", buses["/OUT$i"].name)
        }
        assertEquals(Color.ofBytes(255, 0, 255), buses["/IN0"].values.schematicColor)
        assertEquals(Color.ofBytes(255, 153, 0), buses["/OUT0"].values.schematicColor)
        assertEquals("Input", buses["/IN[0..7]"].name)
        assertEquals("Output", buses["/OUT[7..0]"].name)
        val more = NetClassFinder(
            buses.classes.withPattern(
                "PCI{North[0..2] South[3..5]}",
                "Input",
            ).withPattern("MIXED0", "Input").withPattern("MIXED1", "Output"),
        )
        for (net in listOf("North0", "North2", "South3", "South5")) assertEquals("Input", more[net].name)
        assertEquals("Default", more["MIXED[0..1]"].name)
    }

    @Test
    fun labelsGiveNetsMoreThanOneClass() {
        val classes = finder(kicadSchematic("netlists/multinetclasses/multinetclasses"))
        val expected = mapOf(
            "/BUS.SIGNAL" to "CLASS2,CLASS1,Default",
            "/BUS.A0" to "CLASS1,CLASS3,Default",
            "/BUS.A1" to "CLASS1,Default",
            "/BUS.A2" to "CLASS1,CLASS4,Default",
            "/NET_1" to "CLASS2,CLASS3,Default",
            "/NET_2" to "CLASS_COMPLETE",
            "/NET_3" to "CLASS_COMPLETE,CLASS3,CLASS4",
            "/NET_4" to "CLASS_COMPLETE,CLASS3,CLASS4",
        )
        assertEquals(expected, expected.mapValues { (net, _) -> classes[net].name })
    }

    @Test
    fun aNetLeadsToItsBusesAndABusToItsNets() {
        val schematic = kicadSchematic("netlists/hierarchy_aliases/hierarchy_aliases")
        val nets = netsOf(schematic)
        val top = schematic.hierarchy.places[0].path
        val bus = assertNotNull(nets.netOf(top, schematic.items<Label>().first { it.text == "S0{ALIAS1}" }.id))
        assertEquals(listOf("/S0.BOOT.SCL", "/S0.BOOT.SDA"), nets.signalsOf(bus))
        val net = assertNotNull(nets["/S0.BOOT.SDA"])
        assertEquals(listOf("/S0.BOOT.SDA"), nets.signalsOf(net))

        fun ids(net: Net, vararg follow: Follow) = nets.itemsOf(net, *follow).flatMap { (path, items) ->
            items.map { path to it.id }
        }.also { assertEquals(it.size, it.toSet().size) }.toSet()
        val own = ids(net)
        assertEquals(own + ids(bus), ids(net, Follow.BUSES).intersect(own + ids(bus)))
        assertTrue(ids(net, Follow.BUSES).size > own.size)
        assertTrue(ids(bus, Follow.MEMBERS).containsAll(own + ids(bus)))
    }

    @Test
    fun busesOfTheSameNetsLeadToEachOther() {
        val nets = netsOf(kicadSchematic("issue9673/issue9673"))
        val alias = assertNotNull(nets["/{MIXED_BUS}"])

        fun ids(net: Net) = nets.itemsOf(net, Follow.BUSES).mapValues { (_, items) -> items.map { it.id } }
        assertEquals(ids(alias), ids(assertNotNull(nets["/{FOO BAR HAM EGGS}"])))
        assertTrue(ids(alias).size > nets.itemsOf(alias).size)
    }

    @Test
    fun aFileOnTwoTopSheetsHasItsNetsTwice() {
        val local = twice(kicadSchematic("net_chains_four_nets_labeled"))
        val label = local.items<Label>().first { it.text == "SIG" }
        val nets = netsOf(local)
        val both = local.hierarchy.places.map { place ->
            val items = nets.itemsOf(assertNotNull(nets.netOf(place.path, label.id)))
            assertEquals(setOf(place.path), items.keys)
            assertTrue(items.getValue(place.path).any { it.id == label.id })
            items
        }
        assertEquals(2, both.size)

        val global = twice(kicadSchematic("NoConnectOnLineWithGlobalLabel"))
        val shared = netsOf(global)
        val items = shared.itemsOf(assertNotNull(shared["test_OK"]))
        assertEquals(global.hierarchy.places.map { it.path }.toSet(), items.keys)
        val (first, second) = items.values.map { all -> all.map { it.id } }
        assertEquals(first, second)
    }

    @Test
    fun aLabelOnNothingNamesABus() {
        val schematic = kicadSchematic("netlists/hierarchy_aliases/hierarchy_aliases")
        val edited = Edited(schematic)
        edited.add(schematic.tops[0].file, label("CANDIDATE_BUS[0..1]", Point(0, 5_000_000)))
        assertEquals(true, edited.nets["/CANDIDATE_BUS[0..1]"]?.isBus)
        edited.checkNames()
    }

    @Test
    fun labelsDoNotNameNetsAfterThemselves() {
        val edited = Edited(kicadSchematic("issue18346"))
        val label = edited.schematic.items<Label>().single { it.id == Uuid.parse("aca19205-a0bf-4ee3-bb76-dee6f12714b1") }
        val path = edited.schematic.hierarchy.places[0].path
        for (variable in listOf("NET_NAME", "SHORT_NET_NAME", "NET_CLASS")) {
            edited.edit(label.id) {
                label.copy(at = Point(1_000_000, 1_000_000), content = label.content.copy(text = "input_\${$variable}"))
            }
            assertEquals("input_", edited.nets.localName(path, label.id))
        }
    }

    @Test
    fun aSheetWithAnotherNameGivesItsNetsOthers() {
        val first = twice(kicadSchematic("netlists/multinetclasses/multinetclasses"))
        val tops = first.tops

        fun named(name: String) = first.withTops(listOf(tops[0].copy(name = name), tops[1].copy(name = "Other")))
        val edited = Edited(named("Power"))
        val label = edited.schematic.items<Label>().first { it.text == "NET_1" }
        for ((name, prefix) in listOf("Power" to "/Power/", "Power/Supply" to "/Power{slash}Supply/", "Power" to "/Power/")) {
            edited.set(named(name))
            val names = edited.schematic.hierarchy.places.map { edited.nets.netOf(it.path, label.id)?.name }
            assertEquals(listOf<String?>("${prefix}NET_1", "/Other/NET_1"), names)
            assertEquals(listOf("CLASS2", "CLASS3"), edited.nets["${prefix}NET_1"]?.netClasses)
            edited.checkNames()
        }
    }

    @Test
    fun aVariableOfTheProjectNamesANet() {
        val edited = Edited(kicadSchematic("issue7203"))
        val label = edited.schematic.items<Label>().first()
        val path = edited.schematic.hierarchy.places[0].path
        edited.edit(label.id) { label.copy(content = label.content.copy(text = "\${CACHE_NAME}")) }
        for (name in listOf("FIRST", "SECOND")) {
            val settings = edited.schematic.settings
            edited.set(edited.schematic.withSettings(settings.copy(variables = settings.variables + ("CACHE_NAME" to name))))
            assertEquals(name, edited.nets.localName(path, label.id))
        }
    }

    @Test
    fun aSheetWithoutItsFileHasNoNets() {
        val schematic = kicadSchematic("netlists/complex_hierarchy/complex_hierarchy")
        val missing = Schematic(schematic.files.filterKeys { it == schematic.tops[0].file }, schematic.tops, schematic.settings)
        assertEquals(
            setOf(schematic.hierarchy.places[0].path),
            netsOf(missing).all.items.flatMap { net ->
                net.subnets.map { it.place.path }
            }.toSet(),
        )
    }

    @Test
    fun stackedPinsMeetOnce() {
        val schematic = kicadSchematic("issue26215/stacked")
        val nets = netsOf(schematic)
        val wiring = assertNotNull(nets.sheet(schematic.hierarchy.places[0].path)).wiring
        assertEquals(6, wiring.items.size)
        assertEquals(6, wiring.meetings.sumOf { it.members.size })
        for (pin in wiring.items.indices) assertEquals(wiring.items.indices.toSet() - pin, wiring.neighbours(pin))
    }

    @Test
    fun netsInASheetHaveTheClassesFromOutside() {
        val schematic = kicadSchematic("netlists/issue14494/issue14494")
        val nets = netsOf(schematic)
        val classes = finder(schematic)
        val inside = schematic.hierarchy.places[1]
        for (label in checkNotNull(schematic.fileAt(inside)).items.items.filterIsInstance<Label>()) {
            if (label.kind != Label.Kind.HIERARCHICAL) continue
            val expected = if (label.text == "B" || label.text == "D") "net_02" else "net_01"
            assertEquals(expected, classes[assertNotNull(nets.netOf(inside.path, label.id)).name].name, label.text)
        }
    }
}
