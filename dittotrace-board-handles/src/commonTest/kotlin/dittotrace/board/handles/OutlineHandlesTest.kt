package dittotrace.board.handles

import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.board.Zone
import dittotrace.drawing.Figure
import dittotrace.geometry.Point
import dittotrace.geometry.toList
import dittotrace.handles.HandleId
import dittotrace.model.Document
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class OutlineHandlesTest {
    private val bench = Bench()

    private fun handles(item: BoardItem) = assertNotNull(item.handles())

    private fun corners(item: BoardItem): List<Point> = when (item) {
        is Zone -> checkNotNull(item.outline).contours.flatMap { it.points.toList() }
        else -> ((item as BoardShape).figure as Figure.Polygon).line.points.toList()
    }

    private fun side(index: Int) = HandleId(index, isSide = true)

    @Test
    fun oneWayMovesAllChosenCorners() {
        val zone = bench.zone(SQUARE)
        val chosen = setOf(HandleId(0), HandleId(2))
        val way = Point(333, -77)
        val now = corners(handles(zone).shifted(chosen, way))
        assertEquals(listOf(SQUARE[0] + way, SQUARE[1], SQUARE[2] + way, SQUARE[3]), now)
    }

    @Test
    fun aSideMovesOnlySquareToItself() {
        val zone = bench.zone(SQUARE)
        val expected = listOf(at(0, 5), at(100, 5), at(100, 100), at(0, 100))
        assertEquals(expected, corners(handles(zone).shifted(setOf(side(0)), at(7, 5))))
        assertEquals(expected, corners(handles(zone).moved(side(0), at(57, 5))))
    }

    @Test
    fun aSideAndItsEndsMoveOnce() {
        val zone = bench.zone(SQUARE)
        val expected = listOf(at(0, 5), at(100, 5), at(100, 100), at(0, 100))
        assertEquals(expected, corners(handles(zone).shifted(setOf(HandleId(1), side(0)), at(7, 5))))
    }

    @Test
    fun aSideOfAnOddLengthLandsWhereItShould() {
        val points = listOf(Point(0, 0), Point(1001, 0), Point(1001, 1001), Point(0, 1001))
        val now = corners(handles(bench.polygon(points)).shifted(setOf(side(0)), Point(501, 500)))
        assertEquals(listOf(Point(0, 500), Point(1001, 500)), now.take(2))
    }

    @Test
    fun aSideStopsWhereItsNeighboursMeet() {
        val roof = listOf(Point(0, 0), Point(20_000, 0), Point(12_000, 8000), Point(8000, 8000))
        val now = corners(handles(bench.polygon(roof)).moved(side(0), Point(10_000, 20_000)))
        assertEquals(listOf(Point(10_000, 10_000), Point(10_000, 10_000)), now.take(2))
    }

    @Test
    fun aSideOfATriangleGoesThroughTheOtherCorner() {
        val triangle = listOf(Point(0, 0), Point(40, 0), Point(20, 30))
        val now = corners(handles(bench.polygon(triangle)).moved(side(0), Point(20, 60)))
        assertEquals(listOf(Point(40, 60), Point(0, 60), Point(20, 30)), now)
    }

    @Test
    fun aSideOfATriangularHoleKeepsTheHoleATriangle() {
        val outline = listOf(Point(0, 0), Point(60, 0), Point(60, 60), Point(0, 60))
        val zone = bench.zone(outline, listOf(Point(20, 20), Point(40, 20), Point(30, 40)))
        assertEquals(Point(30, 20), handles(zone).all.first { it.id == side(4) }.at)
        assertEquals(outline + listOf(Point(25, 30), Point(35, 30), Point(30, 40)), corners(handles(zone).moved(side(4), Point(30, 30))))
    }

    @Test
    fun aSideInLineWithItsNeighboursLeavesTheLine() {
        val points = listOf(at(0, 0), at(30, 0), at(60, 0), at(100, 0), at(100, 100))
        val now = corners(handles(bench.polygon(points)).moved(side(1), at(55, 20)))
        assertEquals(listOf(at(0, 0), at(30, 20), at(60, 20), at(100, 0), at(100, 100)), now)
    }

    @Test
    fun aChangedZoneIsNotFilled() {
        val zone = bench.zone(SQUARE).copy(isFilled = true)
        assertFalse((handles(zone).moved(HandleId(0), at(1, 1)) as Zone).isFilled)
    }

    @Test
    fun sidesWithoutALengthGoUnlessNothingIsLeft() {
        val doubled = bench.polygon(listOf(at(0, 0), at(0, 0), at(100, 0), at(100, 100), at(100, 100), at(0, 0)))
        assertEquals(
            listOf(at(0, 0), at(100, 0), at(100, 100)),
            corners(doubled.withoutEmptySides()).sorted().let {
                listOf(it[0], it[1], it[2])
            },
        )
        assertEquals(3, corners(doubled.withoutEmptySides()).size)
        val collapsed = SQUARE.take(3).indices.fold(bench.polygon(SQUARE.take(3)) as BoardItem) { item, i ->
            handles(item).moved(HandleId(i), at(35, 55))
        }
        assertEquals(3, corners(collapsed.withoutEmptySides()).size)
    }

    @Test
    fun cornersAreAddedWhereTheOutlineIsNearest() {
        val polygon = bench.polygon(SQUARE)
        val handle = bench.handle(polygon)
        val added = assertNotNull(bench.board.withCornerAdded(handle, at(40, -20)))
        assertEquals(listOf(at(0, 0), at(40, 0)) + SQUARE.drop(1), corners(added.items[handle]))
        val last = assertNotNull(bench.board.withCornerAdded(handle, at(-10, 30)))
        assertEquals(SQUARE + at(0, 30), corners(last.items[handle]))
        val middle = assertNotNull(bench.board.withCornerAdded(handle, at(-10, -10)))
        assertEquals(listOf(at(0, 0), at(50, 0)) + SQUARE.drop(1), corners(middle.items[handle]))
    }

    @Test
    fun cornersAreRemovedAndCut() {
        val zone = bench.zone(SQUARE, listOf(at(30, 30), at(70, 30), at(50, 70)))
        val handle = bench.handle(zone)
        val board = bench.board
        assertEquals(SQUARE.drop(1), corners(assertNotNull(board.withCornerRemoved(handle, HandleId(0))).items[handle]).take(3))
        assertEquals(SQUARE, corners(assertNotNull(board.withCornerRemoved(handle, HandleId(5))).items[handle]))
        val cut = corners(assertNotNull(board.withCornerCut(handle, HandleId(0))).items[handle])
        assertEquals(listOf(at(0, 25), at(25, 0)) + SQUARE.drop(1), cut.take(5))
        val triangle = bench.polygon(SQUARE.take(3))
        assertEquals(null, bench.board.withCornerRemoved(bench.handle(triangle), HandleId(0)))
    }

    @Test
    fun linesAndArcsArePartedAtACorner() {
        val line = bench.line(at(0, 0), at(100, 0))
        val next = bench.line(at(100, 0), at(100, 100))
        val held = listOf(line to Constraint.Anchor.END, next to Constraint.Anchor.START)
            .map { (item, anchor) -> Constraint.Member(item.id, anchor) }
        val joint = bench.constrain(Constraint.Kind.COINCIDENT, held[0], held[1])
        val board = assertNotNull(bench.board.withCornerAdded(bench.handle(line), at(30, 10)))
        val rest = board.all<BoardShape>().last()
        assertEquals(Figure.Segment(at(0, 0), at(30, 0)), (board.items[bench.handle(line)] as BoardShape).figure)
        assertEquals(Figure.Segment(at(30, 0), at(100, 0)), rest.figure)
        assertEquals(rest.id, (board.items[bench.handle(joint)] as Constraint).members[0].id)
        val arc = bench.arc(at(0, 0), at(50, -50), at(100, 0))
        val parted = assertNotNull(bench.board.withCornerAdded(bench.handle(arc), at(50, -80))).all<BoardShape>().takeLast(2)
        val (first, second) = parted.map { it.figure as Figure.Arc }
        assertEquals(at(50, 0), first.center)
        assertTrue(first.end == second.start && (first.end - at(50, -50)).length <= 2)
    }

    @Test
    fun cornersAreChangedByCommands() {
        val handle = bench.handle(bench.polygon(SQUARE))
        val document = Document(bench.board)
        document.run(AddCorner(handle, at(40, -20), Uuid(1, 2)))
        assertEquals(5, corners(document.current.items[handle]).size)
        document.run(CutCorner(handle, HandleId(0)))
        assertEquals(6, corners(document.current.items[handle]).size)
        document.run(RemoveCorner(handle, HandleId(0)))
        assertEquals(5, corners(document.current.items[handle]).size)
        assertEquals(listOf("Remove Corner", "Chamfer Corner", "Add Corner"), document.undoable)
        assertTrue(document.run(RemoveCorner(99, HandleId(0))) is Outcome.Refused)
        repeat(3) { document.undo() }
        assertEquals(SQUARE, corners(document.current.items[handle]))
    }
}
