package dittotrace.schematic.editing

import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.schematic.BusEntry
import dittotrace.schematic.Label
import dittotrace.schematic.NoConnect
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetFile
import dittotrace.schematic.SheetSide
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MovingTest {
    /** The sheet once the items numbered [moved] went by ([dx], [dy]). */
    private fun moved(items: List<SchematicItem>, moved: Set<Int>, dx: Int, dy: Int, pull: WirePull = WirePull.SQUARE): SheetFile {
        val file = sheetOf(items)
        return file.edited {
            val handles = file.items.handles
            move(moved.associate { handles[it] to Point(dx, dy) }, emptyList(), WireMoves(pull, pitch = 10))
        }
    }

    private fun line(x1: Int, y1: Int, x2: Int, y2: Int) = Point(x1, y1) to Point(x2, y2)

    private val left = part(-100, -500, 100, 1000, Point(0, 0) to SheetSide.RIGHT, Point(0, 20) to SheetSide.RIGHT)

    private fun right(vararg rows: Int) = part(200, -500, 100, 1000, *Array(rows.size) { Point(200, rows[it]) to SheetSide.LEFT })

    @Test
    fun wireBetweenPinsGetsABend() {
        val items = listOf(left, right(0), wire(0, 0, 200, 0))
        assertEquals(listOf(line(0, 0, 200, 0), line(200, 0, 200, 50)), moved(items, setOf(1), 0, 50).lines)
        assertEquals(listOf(line(0, 0, 150, 0)), moved(items, setOf(1), -50, 0).lines)
        assertEquals(listOf(line(0, 0, 150, 0), line(150, 0, 150, 50)), moved(items, setOf(1), -50, 50).lines)
        assertEquals(listOf(line(0, 0, 200, 0), line(200, 0, 200, 50), line(200, 50, 240, 50)), moved(items, setOf(1), 40, 50).lines)
        assertEquals(listOf(line(0, 0, 240, 50)), moved(items, setOf(1), 40, 50, WirePull.STRAIGHT).lines)
        assertEquals(listOf(line(0, 0, 200, 0)), moved(items, setOf(1), 40, 50, WirePull.NONE).lines)
    }

    /** Whichever way they go, wires side by side do not touch each other. */
    @Test
    fun wiresSideBySideTurnOneAfterTheOther() {
        val items = listOf(left, right(0, 20), wire(0, 0, 200, 0), wire(0, 20, 200, 20))
        for (by in listOf(50, -50, 20, -20)) {
            val lines = moved(items, setOf(1), 0, by).lines
            assertEquals(5, lines.size)
            val upright = lines.filter { (a, b) -> a.x == b.x }
            assertEquals(setOf(190, 200), upright.map { it.first.x }.toSet())
            val first = upright.single { (a, b) -> minOf(a.y, b.y) == minOf(0, by) && maxOf(a.y, b.y) == maxOf(0, by) }
            assertEquals(if (by > 0) 200 else 190, first.first.x)
        }
    }

    @Test
    fun cornersMakeRoom() {
        val items = listOf(left, wire(0, 0, 100, 0), wire(100, 0, 100, 300), part(50, 300, 100, 100, Point(100, 300) to SheetSide.TOP))
        assertEquals(listOf(line(0, 0, 130, 0), line(130, 0, 130, 340)), moved(items, setOf(3), 30, 40).lines)
        assertEquals(listOf(line(30, 40, 100, 40), line(100, 40, 100, 300)), moved(items, setOf(0), 30, 40).lines)
    }

    @Test
    fun freeEndsAndTheirLabelsGoAlong() {
        val label = label("A", 200, 0)
        val result = moved(listOf(left, wire(0, 0, 200, 0), label), setOf(0), 10, 50)
        assertEquals(listOf(line(10, 50, 200, 50)), result.lines)
        assertEquals(Point(200, 50), result.items.items.filterIsInstance<Label>().single().at)
    }

    @Test
    fun wireLeavesAJunctionBehind() {
        val items =
            listOf(
                part(100, -50, 100, 100, Point(100, 0) to SheetSide.LEFT),
                wire(0, 0, 100, 0),
                wire(0, -100, 0, 0),
                wire(0, 0, 0, 100),
                dot(0, 0),
            )
        val result = moved(items, setOf(0), 0, 50)
        assertEquals(listOf(Point(0, 50)), result.dots)
        assertEquals(listOf(line(0, -100, 0, 50), line(0, 50, 0, 100), line(0, 50, 100, 50)), result.lines)
    }

    @Test
    fun pinsThatTouchedAreJoined() {
        val items = listOf(left, right().copy(at = Point.ZERO, pins = right(0).pins.map { it.copy(at = Point.ZERO) }))
        assertEquals(listOf(line(0, 0, 50, 0)), moved(items, setOf(1), 50, 0).lines)
        assertEquals(listOf(line(0, 0, 50, 0), line(50, 0, 50, 50)), moved(items, setOf(1), 50, 50).lines)
        assertEquals(emptyList(), moved(items, setOf(0, 1), 50, 50).lines)
    }

    @Test
    fun wirePulledAsideDrawsOutItsEnds() {
        val pins = left.copy(pins = left.pins.take(1))
        val result = moved(listOf(pins, right(0), wire(0, 0, 200, 0), label("A", 50, 0)), setOf(2), 10, 50)
        assertEquals(listOf(line(0, 0, 0, 50), line(0, 50, 200, 50), line(200, 0, 200, 50)), result.lines)
        assertEquals(Point(60, 50), result.items.items.filterIsInstance<Label>().single().at)
    }

    @Test
    fun labelsStayOnWiresThatMoveAlong() {
        fun labels(at: Int, dx: Int, dy: Int) = moved(
            listOf(left, right(0), wire(0, 0, 200, 0), label("A", at, 0)),
            setOf(1),
            dx,
            dy,
        ).items.items.filterIsInstance<Label>().single().at
        assertEquals(Point(50, 0), labels(50, 40, 50))
        assertEquals(Point(100, 0), labels(150, -100, 0))
        assertEquals(Point(200, 50), labels(200, 0, 50))
    }

    @Test
    fun labelDrawsAWireOutOfAnother() {
        val items = listOf(left, right(0), wire(0, 0, 200, 0), label("A", 50, 0))
        val aside = moved(items, setOf(3), 0, -40)
        assertEquals(listOf(line(0, 0, 50, 0), line(50, -40, 50, 0), line(50, 0, 200, 0)), aside.lines)
        assertEquals(listOf(Point(50, 0)), aside.dots)
        assertEquals(listOf(line(0, 0, 200, 0)), moved(items, setOf(3), 30, 0).lines)
    }

    @Test
    fun entriesGoWithTheirBusAndSlideAlongIt() {
        val entry = BusEntry(Uuid.random(), Point(100, 0), Point(20, 20))
        val items =
            listOf(
                bus(100, -200, 100, 200),
                entry,
                wire(120, 20, 300, 20),
                right(20).copy(
                    at = Point(300, -500),
                    pins = right(0).pins.map {
                        it.copy(at = Point(300, 20))
                    },
                ),
            )
        fun SheetFile.entry() = this.items.items.filterIsInstance<BusEntry>().single().at
        val withBus = moved(items, setOf(0), -30, 0)
        assertEquals(Point(70, 0), withBus.entry())
        assertTrue(line(90, 20, 300, 20) in withBus.lines)
        val withWire = moved(items.dropLast(1), setOf(2), 0, 50)
        assertEquals(Point(100, 50), withWire.entry())
        assertTrue(line(120, 70, 300, 70) in withWire.lines)
    }

    @Test
    fun crossesGoWithTheirPins() {
        val result = moved(listOf(left, NoConnect(Uuid.random(), Point.ZERO)), setOf(0), 7, 8)
        assertEquals(Point(7, 8), result.items.items.filterIsInstance<NoConnect>().single().at)
    }

    @Test
    fun endOfAWireMovesAlone() {
        val file = sheetOf(listOf(left, wire(0, 0, 200, 0)))
        val handle = file.items.handles[1]
        fun ended(by: Point) = file.edited { move(emptyMap(), listOf(Tug(handle, Point(200, 0), by)), WireMoves(pitch = 10)) }.lines
        assertEquals(listOf(line(0, 0, 230, 0)), ended(Point(30, 0)))
        assertEquals(listOf(line(0, 0, 200, 0), line(200, 0, 200, 40)), ended(Point(0, 40)))
    }

    @Test
    fun pinsSlideAlongTheEdge() {
        val sheet =
            part(0, 0, 100, 60, Point(100, 10) to SheetSide.RIGHT, Point(100, 30) to SheetSide.RIGHT, Point(0, 10) to SheetSide.LEFT)
        val (a, b, c) = sheet.pins.map { it.id }
        fun Sheet.places() = pins.map { it.at to it.side }
        assertEquals(Point(100, 40) to SheetSide.RIGHT, sheet.withPinsMoved(setOf(b), Point(5, 10)).places()[1])
        assertEquals(Point(50, 60) to SheetSide.BOTTOM, sheet.withPinsMoved(setOf(b), Point(-50, 40)).places()[1])
        assertEquals(
            listOf(Point(80, 0) to SheetSide.TOP, Point(100, 0) to SheetSide.TOP),
            sheet.withPinsMoved(setOf(a, b), Point(-20, -40)).places().take(2),
        )
        assertEquals(sheet.places()[2], sheet.withPinsMoved(setOf(a, b), Point(0, 5)).places()[2])
        assertEquals(Point(0, 60) to SheetSide.BOTTOM, sheet.withPinsMoved(setOf(c), Point(0, 90)).places()[2])
        val file = sheetOf(listOf(sheet, wire(100, 30, 200, 30)))
        val moved = file.edited { moveSheetPins(file.items.handles[0], sheet.withPinsMoved(setOf(b), Point(0, 10)), WireMoves()) }
        assertEquals(listOf(line(100, 40, 200, 40)), moved.lines)
    }

    @Test
    fun moveIsTheSameEachTime() {
        val file = sheetOf(listOf(left, right(0), wire(0, 0, 200, 0)))
        fun ids() = file.edited { move(mapOf(file.items.handles[1] to Point(0, 50)), emptyList(), WireMoves()) }.items.items.map { it.id }
        assertEquals(ids(), ids())
    }
}
