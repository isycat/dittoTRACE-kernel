package dittotrace.schematic.editing

import dittotrace.drawing.StyledText
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetPin
import dittotrace.schematic.SheetSide
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JointTest {
    private fun joint(vararg items: SchematicItem, at: Point = Point.ZERO) = draftOf(*items).jointAt(at)

    private fun sheetWithPin(at: Point) = Sheet(
        Uuid.random(),
        at,
        Point(500, 500),
        fields = emptyList(),
        pins = listOf(SheetPin(Uuid.random(), StyledText("A", styled("").format), at, SheetSide.LEFT)),
    )

    @Test
    fun threeWaysOfOneKindAreAJunction() {
        assertFalse(joint().isJunction)
        assertFalse(joint(wire(0, 0, 0, 100)).isJunction)
        assertFalse(joint(wire(0, 0, 100, 0), wire(0, 0, 0, 100)).isJunction)
        val tee = joint(wire(0, 0, 100, 0), wire(0, 0, -100, 0), wire(0, 0, 0, 100))
        assertTrue(tee.takesDot)
        assertFalse(tee.hasEntry)
        assertFalse(tee.entryJoinsWires)
    }

    @Test
    fun crossOfFourEndsIsAJunctionAndOneOfTwoLinesIsNot() {
        assertTrue(joint(wire(0, 0, 100, 0), wire(0, 0, -100, 0), wire(0, 0, 0, 100), wire(0, 0, 0, -100)).isJunction)
        assertFalse(joint(wire(-100, 0, 100, 0), wire(0, -100, 0, 100)).isJunction)
        assertFalse(joint(wire(-100, 0, 0, 0), wire(0, 0, 100, 0), wire(0, -100, 0, 100)).isJunction)
        assertTrue(joint(wire(-100, 0, 100, 0), wire(0, -100, 0, 100), label("A", 0, 0)).isJunction)
        assertTrue(joint(wire(-100, 0, 100, 0), wire(0, -100, 0, 100), dot(0, 0)).let { !it.isJunction && it.hasDot })
    }

    @Test
    fun entryAtABusIsNoJunction() {
        val items = arrayOf(bus(0, 0, 0, ENTRY), entry(0, 0))
        val root = joint(*items)
        assertTrue(root.hasEntry && !root.isJunction)
        val loose = joint(*items, at = Point(ENTRY, ENTRY))
        assertTrue(loose.hasEntry && !loose.isJunction && !loose.entryJoinsWires)
        val wired = joint(entry(0, 0), wire(ENTRY, ENTRY, 2 * ENTRY, ENTRY), at = Point(ENTRY, ENTRY))
        assertTrue(wired.hasEntry && !wired.isJunction && !wired.entryJoinsWires)
    }

    @Test
    fun wireAndBusDoNotMeet() {
        val end = joint(bus(0, 0, 0, ENTRY), wire(0, 0, ENTRY, 0))
        assertFalse(end.isJunction || end.hasEntry || end.entryJoinsWires)
        val crossing = joint(bus(0, 0, 0, -ENTRY), bus(0, 0, 0, ENTRY), wire(0, 0, ENTRY, 0), wire(0, 0, -ENTRY, 0))
        assertFalse(crossing.isJunction || crossing.hasEntry || crossing.entryJoinsWires)
    }

    @Test
    fun wireAtTheRootOfAnEntryTakesNoDot() {
        val end = joint(bus(0, 0, 0, ENTRY), wire(0, 0, ENTRY, 0), entry(0, 0))
        assertFalse(end.isJunction || end.entryJoinsWires)
        val passing = joint(bus(0, 0, 0, -ENTRY), bus(0, 0, 0, ENTRY), wire(0, 0, ENTRY, 0), wire(0, 0, -ENTRY, 0), entry(0, 0))
        assertTrue(passing.isJunction && passing.hasEntry && !passing.entryJoinsWires && !passing.takesDot)
    }

    @Test
    fun wiresFromAnEntryAreAJunction() {
        val at = Point(ENTRY, ENTRY)
        val right = wire(ENTRY, ENTRY, 2 * ENTRY, ENTRY)
        val down = wire(ENTRY, ENTRY, ENTRY, 2 * ENTRY)
        val corner = joint(bus(0, 0, 0, ENTRY), right, down, entry(0, 0), at = at)
        assertTrue(corner.entryJoinsWires && corner.takesDot)
        val tee = joint(bus(0, 0, 0, ENTRY), right, down, wire(ENTRY, ENTRY, ENTRY, 0), entry(0, 0), at = at)
        assertTrue(tee.entryJoinsWires && tee.takesDot)
    }

    @Test
    fun pinOfASheetIsAWayOfItsOwn() {
        assertFalse(joint(sheetWithPin(Point.ZERO), wire(0, 0, 100, 0)).isJunction)
        assertTrue(joint(sheetWithPin(Point.ZERO), wire(0, 0, 100, 0), wire(0, 0, 0, 100)).takesDot)
    }

    @Test
    fun forkOfABusAtAnEntryIsAJunction() {
        val entry = entry(0, 0)
        assertTrue(joint(bus(-ENTRY, 0, 0, 0), bus(0, 0, ENTRY, 0), bus(0, 0, 0, -ENTRY), entry).let { it.entryJoinsBuses && it.takesDot })
        assertTrue(joint(bus(-ENTRY, 0, ENTRY, 0), bus(0, 0, 0, -ENTRY), entry).needsDot)
        assertFalse(joint(bus(-ENTRY, 0, 0, 0), bus(0, 0, ENTRY, 0), entry).takesDot)
        assertFalse(joint(bus(-ENTRY, 0, ENTRY, 0), bus(0, -ENTRY, 0, ENTRY), entry).entryJoinsBuses)
    }

    @Test
    fun waysAlmostInOneDirectionAreCountedApart() {
        assertEquals(3, joint(wire(0, 0, 100_000, 0), wire(0, 0, 100_000, 1), wire(0, 0, 0, 100)).wires)
    }
}
