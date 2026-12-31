package dittotrace.schematic.connectivity

import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.schematic.BusEntry
import dittotrace.schematic.Junction
import dittotrace.schematic.Label
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.Line
import dittotrace.schematic.PinType
import dittotrace.schematic.PowerScope
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull

/** What is connected on single sheets, built here. */
class WiringTest {
    private val center = Point(100000, 100000)

    private fun pin(number: String, type: PinType = PinType.PASSIVE, at: Point = Point.ZERO, name: String = "") =
        LibraryPin(number, name, type, at = at)

    private fun netOf(schematic: Schematic, item: SchematicItem, nets: Nets = netsOf(schematic)) =
        assertNotNull(nets.netOf(schematic.hierarchy.places[0].path, item.id))

    private fun nameOf(vararg items: Any): String {
        val schematic = schematicOf(*items)
        return netOf(schematic, items.first { it is SchematicItem } as SchematicItem).name
    }

    @Test
    fun aLabelNamesWiresThatCrossUnderIt() {
        val across = wire(Point(-1000, 0), Point(1000, 0))
        val down = wire(Point(0, -1000), Point(0, 1000))
        val schematic = schematicOf(across, down, label("N", Point.ZERO))
        val nets = netsOf(schematic)
        assertEquals("/N", netOf(schematic, across, nets).name)
        assertEquals("/N", netOf(schematic, down, nets).name)
        assertEquals(1, nets.all.size)
        assertEquals(2, netsOf(schematicOf(across, down)).all.size)
    }

    @Test
    fun aJunctionInTheMiddleOfAWireJoinsIt() {
        val across = wire(Point(-1000, 0), Point(1000, 0))
        val down = wire(Point.ZERO, Point(0, -1000))
        assertEquals(1, netsOf(schematicOf(across, Junction(Uuid.random(), Point.ZERO), down)).all.size)
    }

    @Test
    fun aBusThatForksAtAnEntryIsOneBus() {
        val across = wire(Point(-50000, 0), Point(50000, 0), Line.Kind.BUS)
        val down = wire(Point.ZERO, Point(0, 50000), Line.Kind.BUS)
        val entry = BusEntry(Uuid.random(), Point.ZERO, Point(25400, 25400))
        val schematic = schematicOf(across, down, entry, Junction(Uuid.random(), Point.ZERO), label("D[0..1]", Point(-50000, 0)))
        val nets = netsOf(schematic)
        assertEquals("/D[0..1]", netOf(schematic, across, nets).name)
        assertEquals(netOf(schematic, across, nets).id, netOf(schematic, down, nets).id)
    }

    @Test
    fun pinsThatAreNotToBeConnectedStayApart() {
        val alone = pin("1", PinType.NO_CONNECT)
        for (other in listOf(alone, pin("1", PinType.INPUT))) {
            val schematic = schematicOf(TestPart("U1", center, alone), TestPart("U2", center, other))
            val names = netsOf(schematic).netsOfPins(schematic)
            assertNotEquals(assertNotNull(names["U1.1"]), assertNotNull(names["U2.1"]))
        }
        val onOne = schematicOf(TestPart("U1", center, alone, pin("2", PinType.NO_CONNECT)))
        val names = netsOf(onOne).netsOfPins(onOne)
        assertNotEquals(names["U1.1"], names["U1.2"])
    }

    @Test
    fun pinsOfOneNumberAndJumperedPinsAreConnected() {
        val pins = arrayOf(
            pin("1", PinType.POWER_INPUT, name = "VCC"),
            pin("2", PinType.INPUT, Point(1000, 0), "A"),
            pin("2", PinType.INPUT, Point(2000, 0), "B"),
            pin("3", PinType.INPUT, Point(3000, 0), "C"),
            pin("4", PinType.INPUT, Point(4000, 0), "D"),
        )

        fun neighbours(joinsPinsOfOneNumber: Boolean, vararg joined: Set<String>): List<List<String>> {
            val part = TestPart("U1", center, *pins, joined = joined.toList(), joinsPinsOfOneNumber = joinsPinsOfOneNumber)
            val schematic = schematicOf(part)
            val wiring = assertNotNull(netsOf(schematic).sheet(schematic.hierarchy.places[0].path)).wiring
            return wiring.pinsOf(part.symbol.id).map { at -> wiring.items[at].pin?.name.orEmpty() to wiring.neighbours(at) }
                .sortedBy { it.first }
                .map { (name, others) -> listOf(name) + others.map { wiring.items[it].pin?.name.orEmpty() } }
        }
        val apart = listOf(listOf("A"), listOf("B"), listOf("C"), listOf("D"), listOf("VCC"))
        assertEquals(apart, neighbours(false))
        assertEquals(
            listOf(listOf("A", "B"), listOf("B", "A"), listOf("C", "D"), listOf("D", "C"), listOf("VCC")),
            neighbours(true, setOf("3", "4")),
        )
        assertEquals(apart, neighbours(false, setOf("3", "9")))
        assertEquals(apart, neighbours(false, setOf("8", "9")))
        assertEquals(apart, neighbours(false, setOf("3")))
    }

    @Test
    fun aStackOfPinsIsJumperedByAnyOfItsNumbers() {
        val ground = pin("[A1,A12]", at = Point(-50800, 0))
        val shield = pin("S1", at = Point(50800, 0))
        val joined = schematicOf(TestPart("J1", center, ground, shield, joined = listOf(setOf("A1", "S1"))))
        val names = netsOf(joined).netsOfPins(joined)
        assertEquals(assertNotNull(names["J1.[A1,A12]"]), names["J1.S1"])

        val self = TestPart("J1", center, ground, joined = listOf(setOf("A1", "A12")))
        val schematic = schematicOf(self)
        val wiring = assertNotNull(netsOf(schematic).sheet(schematic.hierarchy.places[0].path)).wiring
        assertEquals(emptySet(), wiring.neighbours(wiring.pinsOf(self.symbol.id).single()))
    }

    @Test
    fun jumpersToPinsThatAreNotThereDoNothing() {
        val schematic = kicadSchematic("issue23058/issue23058")
        val names = netsOf(schematic).netsOfPins(schematic)
        assertEquals(names.size, names.keys.toSet().size)
    }

    @Test
    fun theBestNameWins() {
        val regular = TestPart("U1", Point.ZERO, pin("1", PinType.OUTPUT, name = "P"))
        val local = TestPart("L_PWR", Point.ZERO, pin("1", PinType.POWER_INPUT, name = "P"), power = PowerScope.LOCAL)
        val global = TestPart("G_PWR", Point.ZERO, pin("1", PinType.POWER_INPUT, name = "P"), power = PowerScope.GLOBAL)
        val stub = wire(Point.ZERO, Point(1000, 0))
        assertEquals("unconnected-(U1-P-Pad1)", nameOf(stub, regular))
        assertEquals("/L_PWR", nameOf(stub, regular, local))
        assertEquals("G_PWR", nameOf(stub, regular, local, global))
        assertEquals("/AAA", nameOf(stub, label("BBB", Point.ZERO), label("AAA", Point.ZERO)))
        assertEquals("/VCC", nameOf(stub, label("Net-Pad1", Point.ZERO), label("VCC", Point.ZERO)))
        assertEquals("/BUS[1..4]", nameOf(stub, label("BUS[1..3]", Point.ZERO), label("BUS[1..4]", Point.ZERO)))
        val groups = listOf("BUS{ ONE TWO THREE }", "BUS{ ONE TWO THREE FOUR }").map { label(it, Point.ZERO) }
        assertEquals("/BUS{ ONE TWO THREE FOUR }", nameOf(stub, *groups.toTypedArray()))
    }

    @Test
    fun localLabelsStayOnTheirTopSheet() {
        val schematic = schematicOf(*listOf("a", "b", "c").map { it to listOf(label("LOCAL", Point.ZERO)) }.toTypedArray())
        val nets = netsOf(schematic)
        assertEquals(3, nets.all.size)
        assertEquals(3, nets.names.toSet().size)
        val shared = schematicOf(*listOf("a", "b").map { it to listOf(label("X", Point.ZERO, Label.Kind.GLOBAL)) }.toTypedArray())
        assertEquals(setOf("X"), netsOf(shared).names.toSet())
    }

    @Test
    fun netsThatAnEditWouldJoinAreTold() {
        val first = TestPart("U1", Point.ZERO, pin("1"), pin("2", at = Point(0, 50000)))
        val second = TestPart("U2", Point(100000, 0), pin("1"), pin("2", at = Point(0, 50000)))
        val lone = TestPart("U3", Point(0, 200000), pin("1"))
        val upper = wire(Point.ZERO, Point(100000, 0))
        val lower = wire(Point(0, 50000), Point(100000, 50000))
        val now = schematicOf(first, second, lone, upper, lower, label("CLK", Point.ZERO))
        val forecast = NetForecast(StoppedClock)

        fun then(old: SchematicItem, new: SchematicItem): List<NetJoin> {
            val file = now.files.getValue("a")
            val items = file.items.edited { file.items.forEach { handle, item -> if (item === old) set(handle, new) } }
            return forecast.joins(now, now.withFile("a", file.copy(items = items)))
        }
        assertEquals(emptyList(), forecast.joins(now, now))
        assertEquals(emptyList(), then(lower, lower.copy(end = Point(90000, 50000))))
        val slanted = then(lower, lower.copy(end = Point(100000, 0)))
        assertEquals("/CLK", slanted.single().into)
        assertEquals(2, slanted.single().nets.size)
        // A pin that nothing is joined to yet is no net that could be joined by mistake.
        assertEquals(emptyList(), then(lower, lower.copy(start = Point(0, 200000))))
        assertEquals(slanted, then(lower, lower.copy(end = Point(100000, 0))))
    }
}
