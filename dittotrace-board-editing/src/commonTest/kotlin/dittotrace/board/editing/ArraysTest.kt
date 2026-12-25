package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardText
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.Group
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.TrackSegment
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Transform
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

private const val MM = 1_000_000

class ArraysTest {
    private val random = Random(1)

    private fun newId() = Uuid.random(random)

    private fun at(x: Double, y: Double) = Point((x * MM).toInt(), (y * MM).toInt())

    private fun at(x: Int, y: Int) = Point(x * MM, y * MM)

    private fun axis(first: String, kind: ArrayAxis.Kind, step: Int = 1) = assertNotNull(ArrayAxis.from(first, kind, step))

    private fun ItemArray.ways(place: Point = Point.ZERO) = (0..<size).map { wayOf(it, place) }

    private fun ItemArray.offsets() = ways().map { it.first }

    private fun pad(number: String, at: Point, kind: Pad.Kind = Pad.Kind.SURFACE) =
        Pad(newId(), number, kind, at, PadStack(PadShape()), LayerSet.of(Layer.FRONT_COPPER))

    private fun footprint(reference: String, at: Point): Footprint {
        val text = BoardText(newId(), StyledText(reference, TextFormat(Point(MM, MM))), Point.ZERO, Layer.FRONT_SILK)
        return Footprint(
            newId(),
            LibraryId("", ""),
            Layer.FRONT_COPPER,
            Transform(at),
            listOf(FootprintField(FootprintField.REFERENCE, text)),
        )
    }

    private fun board(vararg items: BoardItem) = Board().edited { items.forEach(::add) }

    @Test
    fun axesBeginWithAName() {
        for ((text, kind, offset) in listOf(
            Triple("0", ArrayAxis.Kind.NUMBERS, 0), Triple("1", ArrayAxis.Kind.NUMBERS, 1), Triple("", ArrayAxis.Kind.NUMBERS, null),
            Triple("www", ArrayAxis.Kind.NUMBERS, null), Triple("A", ArrayAxis.Kind.LETTERS, 0),
            Triple("XY", ArrayAxis.Kind.LETTERS, 648), Triple("A0", ArrayAxis.Kind.HEXADECIMAL, 160),
            Triple("G0", ArrayAxis.Kind.HEXADECIMAL, null), Triple("a0", ArrayAxis.Kind.HEXADECIMAL, null),
            Triple("a", ArrayAxis.Kind.LETTERS, 0), Triple("xy", ArrayAxis.Kind.LETTERS, 648),
            Triple("a", ArrayAxis.Kind.CLEAR_LETTERS, 0), Triple("I", ArrayAxis.Kind.CLEAR_LETTERS, null),
        )) {
            assertEquals(offset, ArrayAxis.from(text, kind)?.offset, "$text $kind")
        }
    }

    @Test
    fun axesCountInSteps() {
        fun names(axis: ArrayAxis, count: Int) = (0..<count).joinToString(" ") { axis[it] }
        assertEquals("1 2 3 4 5 6", names(axis("1", ArrayAxis.Kind.NUMBERS), 6))
        assertEquals("A B C", names(axis("A", ArrayAxis.Kind.LETTERS), 3))
        assertEquals("Y Z AA AB", names(axis("Y", ArrayAxis.Kind.LETTERS), 4))
        assertEquals("11 13 15 17 19 21", names(axis("11", ArrayAxis.Kind.NUMBERS, 2), 6))
        assertEquals("a b c", names(axis("a", ArrayAxis.Kind.LETTERS), 3))
        assertEquals("y z aa ab", names(axis("y", ArrayAxis.Kind.LETTERS), 4))
        assertEquals("h j k", names(axis("h", ArrayAxis.Kind.CLEAR_LETTERS), 3))
        assertEquals("2 1 0 -1", names(axis("2", ArrayAxis.Kind.NUMBERS, -1), 4))
        assertEquals("E F 10", names(axis("E", ArrayAxis.Kind.HEXADECIMAL), 3))
    }

    @Test
    fun gridsHaveRowsAndColumns() {
        val grid = ItemArray.Grid(2, 3, at(2, 2))
        assertEquals(listOf(at(0, 0), at(2, 0), at(0, 2), at(2, 2), at(0, 4), at(2, 4)), grid.offsets())
        val byColumn = grid.copy(isByRow = false)
        assertEquals(listOf(at(0, 0), at(0, 2), at(0, 4), at(2, 0), at(2, 2), at(2, 4)), byColumn.offsets())
        assertEquals(listOf(at(0, 0), at(2, 0), at(2, 2), at(0, 2), at(0, 4), at(2, 4)), grid.copy(turnsBack = true).offsets())
        val slanted = grid.copy(slant = at(0.1, 0.2))
        assertEquals(listOf(at(0, 0), at(2.0, 0.2), at(0.1, 2.0), at(2.1, 2.2), at(0.2, 4.0), at(2.2, 4.2)), slanted.offsets())
        assertEquals(listOf(at(-1, -2), at(1, -2), at(-1, 0)), grid.copy(isCentered = true).offsets().take(3))
    }

    @Test
    fun rowsOrColumnsAreStaggered() {
        val grid = ItemArray.Grid(2, 3, at(3, 2), stagger = 3)
        assertEquals(listOf(at(0, 0), at(3, 0), at(1, 2), at(4, 2), at(2, 4), at(5, 4)), grid.offsets())
        assertEquals(listOf(at(0, 0), at(3, 0), at(-1, 2), at(2, 2), at(-2, 4), at(1, 4)), grid.copy(stagger = -3).offsets())
        val columns = grid.copy(stagger = 2, staggersRows = false)
        assertEquals(listOf(at(0, 0), at(3, 1), at(0, 2), at(3, 3), at(0, 4), at(3, 5)), columns.offsets())
    }

    @Test
    fun circlesTurnAboutACenter() {
        val circle = ItemArray.Circle(4, Point.ZERO)
        val offsets = listOf(at(0, 0), at(-10, -10), at(-20, 0), at(-10, 10))
        assertEquals(offsets.mapIndexed { i, way -> way to Angle(90.0 * i) }, circle.ways(at(10, 0)))
        assertEquals(offsets.map { it to Angle.ZERO }, circle.copy(turnsItems = false).ways(at(10, 0)))
        val part = circle.copy(count = 3, step = Angle(45.0))
        val diagonal = at(-2.928932, -7.071068)
        assertEquals(listOf(at(0, 0) to Angle.ZERO, diagonal to Angle(45.0), at(-10, -10) to Angle(90.0)), part.ways(at(10, 0)))
        assertEquals(at(-10, 10) to Angle(-90.0), circle.copy(isClockwise = true).wayOf(1, at(10, 0)))
        assertEquals(at(-10, -10) to Angle(90.0), circle.copy(start = Angle(90.0)).wayOf(0, at(10, 0)))
    }

    @Test
    fun gridsAreNumberedAlongOneOrTwoAxes() {
        val grid = ItemArray.Grid(2, 3, at(1, 1))
        fun names(array: ItemArray, first: ArrayAxis, second: ArrayAxis? = null) =
            (0..<array.size).joinToString(" ") { array.numberOf(it, first, second) }

        val numbers = axis("1", ArrayAxis.Kind.NUMBERS)
        assertEquals("1 2 3 4 5 6", names(grid.copy(isByRow = false), numbers))
        assertEquals("A1 B1 A2 B2 A3 B3", names(grid, axis("A", ArrayAxis.Kind.LETTERS), numbers))
        assertEquals("11 21 31 12 22 32", names(grid.copy(isByRow = false), numbers, numbers))
        assertEquals("5Z 6Z 5AA 6AA 5AB 6AB", names(grid, axis("5", ArrayAxis.Kind.NUMBERS), axis("Z", ArrayAxis.Kind.LETTERS)))
        assertEquals("1 2 3 4", names(ItemArray.Circle(4, Point.ZERO), numbers))
    }

    @Test
    fun padsOfAnArrayGetFreeNumbers() {
        val row = ItemArray.Grid(5, 1, at(1, 0))
        fun numbers(numbering: ArrayNumbering, vararg others: String): List<String> {
            val pad = pad("7", at(0, 0))
            val board = board(pad, pad("", at(0, 9), Pad.Kind.HOLE)).edited { others.forEach { add(pad(it, at(5, 5))) } }
            val made = board.withArray(listOf(pad.id), row, random, numbering).board
            return made.all<Pad>().filter { it.at.y == 0 }.sortedBy { it.at.x }.map { it.number }
        }

        val numbering = ArrayNumbering(axis("1", ArrayAxis.Kind.NUMBERS))
        assertEquals(listOf("2", "4", "5", "6", "7"), numbers(numbering, "1", "3"))
        assertEquals(listOf("1", "2", "3", "4", "5"), numbers(numbering))
        assertEquals(listOf("1", "2", "3", "4", "5"), numbers(numbering.copy(skipsUsed = false), "1", "3"))
    }

    @Test
    fun copiesOfGroupsHaveTheirOwnMembers() {
        val track = TrackSegment(newId(), at(0, 0), at(1, 0), MM / 5, Layer.FRONT_COPPER)
        val part = footprint("R1", at(2, 0))
        val inner = Group(newId(), "inner", listOf(part.id))
        val outer = Group(newId(), "outer", listOf(track.id, inner.id))
        val board = board(track, part, inner, outer)
        val copies = board.withArray(listOf(outer.id), ItemArray.Grid(1, 3, at(0, 5)), random, references = PastedReferences.RENUMBER)
        assertEquals(12, copies.board.items.size)
        assertEquals(
            listOf("R1" to at(2, 0), "R2" to at(2, 5), "R3" to at(2, 10)),
            copies.board.all<Footprint>().map {
                it.reference to
                    it.at
            },
        )
        val last = copies.ids[1]
        val copy = copies.board.all<Group>().single { it.id == last[outer.id] }
        assertEquals(listOf(last[track.id], last[inner.id]), copy.members)
        // What is chosen inside a group stays in it.
        val inside = board.withArray(listOf(part.id), ItemArray.Grid(1, 3, at(0, 5)), random)
        assertEquals(3, inside.board.all<Group>().single { it.name == "inner" }.members.size)
        assertEquals(listOf("R1", "R1", "R1"), inside.board.all<Footprint>().map { it.reference })
    }

    @Test
    fun itemsTurnWithACircle() {
        val track = TrackSegment(newId(), at(10, 0), at(12, 0), MM / 5, Layer.FRONT_COPPER)
        val part = footprint("R1", at(14, 0))
        val made = board(track, part).withArray(listOf(track.id, part.id), ItemArray.Circle(4, Point.ZERO), random).board
        assertEquals(listOf(at(12, 0), at(0, -12), at(-12, 0), at(0, 12)), made.all<TrackSegment>().map { it.end })
        assertEquals(listOf(at(14, 0), at(0, -14), at(-14, 0), at(0, 14)), made.all<Footprint>().map { it.at })
    }

    @Test
    fun chosenItemsAreArranged() {
        val parts = listOf(footprint("R1", at(3, 3)), footprint("R2", at(50, 9)), footprint("R3", at(-4, 0)), footprint("R4", at(1, 1)))
        val board = board(parts[2], parts[0], parts[3], parts[1])
        val now = board.withArranged(parts.map { it.id }, ItemArray.Grid(3, 1, at(5, 0)))
        val places = now.all<Footprint>().associate { it.reference to it.at }
        assertEquals(mapOf("R1" to at(3, 3), "R2" to at(8, 3), "R3" to at(13, 3), "R4" to at(1, 1)), places)
        assertNull(now.placeOf(Group(newId(), "", emptyList())))
    }
}
