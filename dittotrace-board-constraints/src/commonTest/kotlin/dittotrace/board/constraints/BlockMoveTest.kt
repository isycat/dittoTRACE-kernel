package dittotrace.board.constraints

import dittotrace.board.Constraint
import dittotrace.board.Dimension
import dittotrace.drawing.Figure
import dittotrace.files.with
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class BlockMoveTest {
    private val bench = Bench()

    private fun Bench.moveBlock(seeds: Set<Uuid>, pins: List<Pair<Constraint.Member, Point>>, ids: Set<Uuid>, way: Point) =
        BlockMove.of(board, seeds)!!.move(pins, ids, way)

    /** What such a move makes, which must be possible. */
    private fun moved(seeds: Set<Uuid>, pins: List<Pair<Constraint.Member, Point>>, ids: Set<Uuid>, way: Point): Pair<Bench, Set<Uuid>> {
        val (outcome, solution) = bench.moveBlock(seeds, pins, ids, way)
        assertEquals(BlockOutcome.DONE, outcome)
        return Bench(solution.board) to solution.changed
    }

    /** Two lines from (0, 0) and to [end] that share the point (10, 0). */
    private fun pair(end: Point): Pair<Uuid, Uuid> {
        val a = bench.line(at(0, 0), at(10, 0))
        val b = bench.line(at(10, 0), end)
        bench.must(Constraint.Kind.COINCIDENT, a.end, b.start)
        return a to b
    }

    @Test
    fun aFixedEndStays() {
        val line = bench.line(at(0, 0), at(10, 0))
        bench.fix(line.start)
        val way = at(2, 3)
        assertEquals(
            Figure.Segment(at(0, 0), at(10, 0)),
            moved(setOf(line), listOf(line.start to way), emptySet(), way).first.lineOf(line),
        )
        val pins = listOf(line.start to way, line.end to at(12, 3))
        assertEquals(Figure.Segment(at(0, 0), at(12, 3)), moved(setOf(line), pins, emptySet(), way).first.lineOf(line))
        assertEquals(BlockOutcome.REFUSED, bench.moveBlock(setOf(line), emptyList(), setOf(line), way).first)
    }

    @Test
    fun whatIsNextToAFixedPointMoves() {
        val (pinned, free) = pair(at(20, 0))
        bench.fix(pinned.start)
        val (board, _) = moved(setOf(free), listOf(free.end to at(22, 4)), emptySet(), at(2, 4))
        assertEquals(at(22, 4), board.lineOf(free).end)
        assertEquals(at(0, 0), board.lineOf(pinned).start)
    }

    @Test
    fun onlyWhatHeldBeforeIsKept() {
        val holds = bench.line(at(0, 0), at(40, 0))
        val stale = bench.line(at(40, 0), at(80, 10))
        bench.must(Constraint.Kind.COINCIDENT, holds.end, stale.start)
        bench.must(Constraint.Kind.HORIZONTAL, holds.whole)
        bench.must(Constraint.Kind.HORIZONTAL, stale.whole)
        assertFalse(BlockMove.of(bench.board, setOf(holds, stale))!!.isBroken)
        val (board, _) = moved(setOf(holds, stale), listOf(holds.end to at(40, 8)), emptySet(), at(0, 8))
        assertEquals(board.lineOf(holds).start.y, board.lineOf(holds).end.y)

        val slanted = bench.line(at(0, 0), at(40, 10))
        bench.must(Constraint.Kind.HORIZONTAL, slanted.whole)
        val outcome = bench.moveBlock(setOf(slanted), listOf(slanted.end to at(40, 18)), emptySet(), at(0, 8)).first
        assertNotEquals(BlockOutcome.REFUSED, outcome)

        val carried = bench.line(at(0, 0), at(10, 0))
        val apart = bench.line(at(12, 5), at(20, 5))
        bench.must(Constraint.Kind.COINCIDENT, carried.end, apart.start)
        val block = BlockMove.of(bench.board, setOf(carried))!!
        assertFalse(block.isBroken)
        val (result, solution) = block.move(emptyList(), setOf(carried), at(3, 0))
        assertNotEquals(BlockOutcome.REFUSED, result)
        assertFalse(apart in solution.changed)
    }

    @Test
    fun theOtherEndGoesWithWhatIsCarried() {
        val (deformed, carried) = pair(at(20, 0))
        val (board, changed) = moved(setOf(deformed, carried), listOf(deformed.start to at(2, 3)), setOf(carried), at(2, 3))
        assertEquals(at(2, 3), board.lineOf(deformed).start)
        assertEquals(Figure.Segment(at(12, 3), at(22, 3)), board.lineOf(carried))
        assertNear(board.lineOf(carried).start, board.lineOf(deformed).end, 100)
        assertTrue(deformed in changed)
        val pins = listOf(deformed.start to at(-4, 1), deformed.end to at(6, 1))
        val (whole, _) = moved(setOf(deformed, carried), pins, setOf(carried), at(-4, 1))
        assertEquals(Figure.Segment(at(-4, 1), at(6, 1)), whole.lineOf(deformed))
        assertEquals(at(6, 1), whole.lineOf(carried).start)
    }

    @Test
    fun aNeighbourIsPulledAlong() {
        val (deformed, neighbour) = pair(at(10, 10))
        val (board, changed) = moved(setOf(deformed), listOf(deformed.end to at(13, 4)), emptySet(), at(3, 4))
        assertEquals(at(13, 4), board.lineOf(deformed).end)
        assertNear(at(13, 4), board.lineOf(neighbour).start, 100)
        assertEquals(at(10, 10), board.lineOf(neighbour).end)
        assertTrue(neighbour in changed)
    }

    @Test
    fun lockedItemsMoveOnlyWhereTheyAreCarried() {
        val (first, second) = pair(at(10, 10))
        bench.lock(second)
        val (outcome, solution) = bench.moveBlock(setOf(first), emptyList(), setOf(first), at(3, 0))
        assertEquals(BlockOutcome.REFUSED, outcome)
        assertEquals(emptySet(), solution.changed)
        assertEquals(bench.board, solution.board)
        val (board, _) = moved(setOf(second), emptyList(), setOf(second), at(3, 0))
        assertEquals(at(13, 0), board.lineOf(second).start)
        assertNear(at(13, 0), board.lineOf(first).end, 100)
    }

    @Test
    fun aBoundDimensionIsCarried() {
        val line = bench.line(at(0, 0), at(10, 0))
        val dimension = bench.dimension(Dimension.Aligned(), at(10, 0), at(10, 5))
        bench.must(Constraint.Kind.COINCIDENT, line.end, dimension.start)
        val (board, _) = moved(setOf(line), listOf(line.end to at(12, 1)), setOf(dimension), at(2, 1))
        assertEquals(at(12, 1), board.item<Dimension>(dimension).start)
        assertEquals(at(12, 6), board.item<Dimension>(dimension).end)
    }

    @Test
    fun onlyTheHeldCornerOfAPolygonFollows() {
        val points = listOf(at(0, 0), at(10, 0), at(10, 10), at(0, 10))
        val polygon = bench.polygon(points)
        val line = bench.line(at(0, 0), at(0, -10))
        bench.must(Constraint.Kind.COINCIDENT, polygon.corner(0), line.start)
        val (board, _) = moved(setOf(polygon, line), listOf(polygon.corner(2) to at(12, 10)), setOf(line), at(2, 0))
        val corners = board.cornersOf(polygon)
        assertEquals(at(12, 10), corners[2])
        assertNear(board.lineOf(line).start, corners[0], 100)
        assertNear(at(2, 0), corners[0], 100)
        for (i in listOf(1, 3)) assertNear(points[i], corners[i], 100)
    }

    @Test
    fun theWayThereDoesNotMatter() {
        val line = bench.line(at(0, 0), at(10, 0))
        val square = bench.line(at(20, 0), at(20, 10))
        bench.must(Constraint.Kind.PERPENDICULAR, line.whole, square.whole)
        fun after(ways: List<Point>): Figure.Segment {
            val block = BlockMove.of(bench.board, setOf(line))!!
            for (way in ways) {
                assertEquals(BlockOutcome.DONE, block.move(listOf(line.end to at(10, 0) + way), emptySet(), way).first)
            }
            return Bench(block.board).lineOf(square)
        }
        assertEquals(after(listOf(at(0, 5))), after(listOf(at(0, 2), at(0, 5))))
    }

    @Test
    fun whatIsNotModelledIsLeftAlone() {
        val (a, _) = pair(at(20, 0))
        val (outcome, solution) = bench.moveBlock(setOf(a), listOf(a.center to at(5, 5)), emptySet(), Point.ZERO)
        assertEquals(BlockOutcome.FREE, outcome)
        assertEquals(bench.board, solution.board)
    }

    @Test
    fun eachCornerIsMoved() {
        val points = listOf(at(0, 0), at(10, 0), at(13, 8), at(-3, 8))
        val rectangle = bench.rectangle(at(0, 0), at(10, 8))
        val polygon = bench.polygon(points)
        for (id in listOf(rectangle, polygon)) {
            for (i in points.indices) {
                val before = bench.cornersOf(id)
                val model = ConstraintModel(Cluster(listOf(bench.board.constrainable(id)!!), emptyList()))
                assertEquals(BlockOutcome.DONE, model.moveBlock(listOf(id.corner(i) to before[i] + at(3, 2)), emptySet(), Point.ZERO))
                val after = Bench(bench.board.with(model)).cornersOf(id)
                assertEquals(before[i] + at(3, 2), after[i])
                if (id ==
                    polygon
                ) {
                    assertEquals(before.filterIndexed { other, _ -> other != i }, after.filterIndexed { other, _ -> other != i })
                }
            }
        }
    }
}
