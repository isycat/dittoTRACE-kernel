package dittotrace.board.constraints

import dittotrace.board.Constraint
import dittotrace.geometry.Circle
import dittotrace.geometry.Point
import dittotrace.geometry.RealPoint
import dittotrace.geometry.Segment
import dittotrace.model.Uuid
import dittotrace.snapping.SnapCandidate
import dittotrace.snapping.SnapCandidate.Nature
import dittotrace.snapping.SnapCandidate.Tier
import dittotrace.snapping.SnapGuide
import dittotrace.snapping.SnapId
import dittotrace.snapping.SnapPlace
import dittotrace.snapping.SnapResolver
import dittotrace.snapping.SnapResult.Status
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SnapTest {
    private val bench = Bench()

    private fun candidate(place: SnapPlace, tier: Tier = Tier.OBJECT, nature: Nature = Nature.ANCHOR, offset: Double = 0.0) =
        SnapCandidate(SnapId(SnapId.Kind.ITEM, Uuid.ofName("$place")), tier, nature, place, offset)

    private fun upright(x: Number) = candidate(SnapPlace.On(Segment(at(x, -20), at(x, 20))), nature = Nature.CURVE)

    private fun joined(isLocked: Boolean): Pair<Uuid, Uuid> {
        val moved = bench.line(at(0, 0), at(10, 0))
        val neighbour = bench.line(at(10, 0), at(20, 0), isLocked)
        bench.must(Constraint.Kind.COINCIDENT, moved.end, neighbour.start)
        return moved to neighbour
    }

    @Test
    fun anEndSnapsWhereItsConstraintsLetIt() {
        val line = bench.line(at(0, 0), at(10, 0))
        bench.must(Constraint.Kind.HORIZONTAL, line.whole)
        val drag = AnchorDrag.of(bench.board, line.end)!!
        val result = drag.snapping(at(6, 7), listOf(upright(6)))
        assertEquals(Status.OK, result.status)
        assertEquals(6 * MM, result.at.x)
        assertTrue(abs(result.at.y) <= 1000)
        assertEquals(bench.board, drag.board)
        val across = candidate(SnapPlace.On(Segment(at(-20, 20), at(20, 20))))
        assertEquals(Status.IMPOSSIBLE, drag.snapping(at(6, 7), listOf(across)).status)
        val circle = drag.snapping(at(6, 1), listOf(candidate(SnapPlace.On(Circle(at(0, -3), 5 * MM)))))
        assertNear(at(4, 0), circle.at, 100)
    }

    @Test
    fun anEndSnapsExactlyToAnEqualGap() {
        val line = bench.line(at(0, 0), at(10, 0))
        bench.must(Constraint.Kind.FIXED_LENGTH, line.whole, value = 10)
        bench.must(Constraint.Kind.HORIZONTAL, line.whole)
        val gap = candidate(SnapPlace.AtX(10 * MM), nature = Nature.LAYOUT)
        val result = AnchorDrag.of(bench.board, line.end)!!.snapping(at(10, 0), listOf(gap))
        assertEquals(Status.OK to at(10, 0), result.status to result.at)
        assertEquals(1, result.freedom)
    }

    @Test
    fun aShapeSnapsWithWhatHangsOnIt() {
        val (moved, neighbour) = joined(isLocked = false)
        val move = ShapesMove.of(bench.board, setOf(moved))!!
        val target = candidate(SnapPlace.At(at(5, 0))).copy(guides = listOf(SnapGuide(Point.ZERO, at(5, 0))))
        val tried = move.snapping(Point.ZERO)(at(5, 0), listOf(target))
        assertEquals(Triple(Status.OK, at(5, 0), 0), Triple(tried.status, tried.at, tried.freedom))
        assertEquals(bench.board, move.board)
        val result = SnapResolver(trial = move.snapping(Point.ZERO)).resolve(at(5, 0), listOf(target))
        assertEquals(listOf(target.id) to 1, result.accepted to result.guides.size)
        val after = Bench(move.moveBy(result.at)!!.board)
        assertEquals(at(5, 0) to at(15, 0), after.lineOf(moved).let { it.start to it.end })
        assertEquals(at(15, 0), after.lineOf(neighbour).start)
    }

    @Test
    fun whatHangsOnALockedShapeDoesNotSnap() {
        val (moved, _) = joined(isLocked = true)
        val trial = ShapesMove.of(bench.board, setOf(moved))!!.snapping(Point.ZERO)
        val blocked = candidate(SnapPlace.At(at(5, 0)))
        assertEquals(Status.IMPOSSIBLE, trial(at(5, 0), listOf(blocked)).status)
        val grid = candidate(SnapPlace.AtX(0), Tier.GRID, Nature.GRID_AXIS, 1.0)
        val result = SnapResolver(trial = trial).resolve(at(5, 0), listOf(blocked, grid))
        assertEquals(Triple(Status.OK, Point.ZERO, listOf(grid.id)), Triple(result.status, result.at, result.accepted))
    }

    @Test
    fun aShapeSnapsAlongTheLineItIsOn() {
        val moved = bench.line(at(0, 0), at(10, 0))
        bench.must(Constraint.Kind.POINT_ON_LINE, moved.start, bench.line(at(-20, 0), at(20, 0), isLocked = true).whole)
        val trial = ShapesMove.of(bench.board, setOf(moved))!!.snapping(Point.ZERO)
        assertEquals(at(5, 0), trial(at(5, 3), emptyList()).at)
        val slanted = candidate(SnapPlace.Along(at(5, -20), RealPoint(0.0, 40.0)), nature = Nature.CURVE)
        for (vertical in listOf(upright(5), slanted)) {
            val result = trial(at(5, 3), listOf(vertical))
            assertEquals(Triple(Status.OK, at(5, 0), 1), Triple(result.status, result.at, result.freedom))
        }
    }

    @Test
    fun shapesThatCannotMoveTogetherStay() {
        val lines = listOf(bench.line(at(0, 0), at(10, 0)), bench.line(at(0, 10), at(10, 10)))
        val guides = listOf(at(-100, 0) to at(100, 0), at(-100, 9) to at(100, 11)).map { (a, b) -> bench.line(a, b, isLocked = true) }
        for ((line, guide) in lines.zip(guides)) bench.must(Constraint.Kind.POINT_ON_LINE, line.start, guide.whole)
        val result = ShapesMove.of(bench.board, lines.toSet())!!.snapping(Point.ZERO)(at(20, 5), emptyList())
        assertEquals(Status.OK to Point.ZERO, result.status to result.at)
    }

    @Test
    fun pinnedShapesSnapWhereTheyAre() {
        val bottom = bench.line(at(0, 0), at(10, 0))
        val right = bench.line(at(10, 0), at(10, 10))
        bench.must(Constraint.Kind.COINCIDENT, bottom.end, right.start)
        bench.fix(bottom.start)
        val result = ShapesMove.of(bench.board, setOf(bottom, right))!!.snapping(Point.ZERO)(Point.ZERO, emptyList())
        assertEquals(Status.OK to Point.ZERO, result.status to result.at)
    }

    @Test
    fun nothingSnapsWhereConstraintsDoNotHold() {
        val line = bench.line(at(0, 0), at(12, 0))
        bench.must(Constraint.Kind.FIXED_LENGTH, line.whole, value = 10)
        bench.must(Constraint.Kind.FIXED_LENGTH, line.whole, value = 11)
        assertEquals(Status.BASE_CONFLICT, AnchorDrag.of(bench.board, line.end)!!.snapping(at(1, 1), emptyList()).status)
        assertEquals(Status.BASE_CONFLICT, ShapesMove.of(bench.board, setOf(line))!!.snapping(Point.ZERO)(at(1, 1), emptyList()).status)
        assertNull(ShapesMove.of(Bench().board, setOf(line)), "nothing is constrained")
    }
}
