package dittotrace.board.constraints

import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Uuid
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** What constraints a new shape is meant to have. */
class SuggestionTest {
    private val bench = Bench()
    private val drawn = Uuid.random(Random(99))

    private fun suggested(figure: Figure, withAxis: Boolean = false, layer: Layer = Layer.EDGE_CUTS): List<Pair<Constraint, Boolean>> {
        val shape = BoardShape(drawn, Graphic(figure, Stroke(100_000)), layer)
        return ConstraintPlaces(bench.board, layer = layer).suggestedFor(shape, withAxis).map { it.constraint to it.needsSolving }
    }

    private fun List<Pair<Constraint, Boolean>>.kinds() = map { it.first.kind }

    private fun assertOne(kind: Constraint.Kind, members: List<Constraint.Member>, needsSolving: Boolean, figure: Figure) {
        val (constraint, needs) = suggested(figure).single()
        assertEquals(kind, constraint.kind)
        assertEquals(members, constraint.members)
        assertEquals(needsSolving, needs)
    }

    @Test
    fun endsAreBoundToWhatTheyTouch() {
        val target = bench.line(at(0, 0), at(10, 0))
        assertOne(Constraint.Kind.COINCIDENT, listOf(drawn.start, target.end), false, Figure.Segment(at(10, 0), at(10, 10)))
        assertOne(Constraint.Kind.MIDPOINT, listOf(drawn.start, target.whole), false, Figure.Segment(at(5, 0), at(5, 8)))
        assertOne(Constraint.Kind.POINT_ON_LINE, listOf(drawn.start, target.whole), false, Figure.Segment(at(3, 0), at(3, 8)))
        bench.must(Constraint.Kind.COINCIDENT, drawn.start, target.end)
        assertEquals(emptyList(), suggested(Figure.Segment(at(10, 0), at(10, 10))))
    }

    @Test
    fun arcsThatGoOnAsALineTouchIt() {
        val target = bench.line(at(0, 0), at(10, 0))
        val smooth = suggested(Figure.Arc.through(at(10, 0), Point(13_536_000, 1_464_000), at(15, 5)))
        assertEquals(listOf(Constraint.Kind.COINCIDENT, Constraint.Kind.TANGENT), smooth.kinds())
        assertEquals(listOf(target.whole, drawn.whole), smooth[1].first.members)
        assertTrue(smooth[1].second)
        val steep = suggested(Figure.Arc.through(at(10, 0), at(13, -1), at(18, 4)))
        assertEquals(listOf(Constraint.Kind.COINCIDENT), steep.kinds())
        assertEquals(listOf(Constraint.Kind.COINCIDENT), suggested(Figure.Segment(at(10, 0), at(20, 0))).kinds())
    }

    @Test
    fun aChordTouchesItsArcOnce() {
        bench.arc(at(0, 0), Point(10 * MM, -839_200), at(20, 0))
        val kinds = suggested(Figure.Segment(at(0, 0), at(20, 0))).kinds()
        assertEquals(2, kinds.count { it == Constraint.Kind.COINCIDENT })
        assertEquals(1, kinds.count { it == Constraint.Kind.TANGENT })
    }

    @Test
    fun placesBesideALineAreMeantToBeOnIt() {
        val target = bench.line(at(5, 5), at(5, 15))
        assertOne(Constraint.Kind.POINT_ON_LINE, listOf(target.end, drawn.whole), true, Figure.Segment(at(0, 15.1), at(10, 15.1)))
        assertEquals(emptyList(), suggested(Figure.Segment(at(0, 15.5), at(10, 15.5))))
        assertEquals(emptyList(), suggested(Figure.Segment(at(5.1, 15), at(15, 15))))
    }

    @Test
    fun linesOnAnAxisStaySoWhereAsked() {
        val level = Figure.Segment(at(0, 0), at(10, 0))
        assertEquals(listOf(Constraint.Kind.HORIZONTAL), suggested(level, withAxis = true).kinds())
        assertEquals(listOf(Constraint.Kind.VERTICAL), suggested(Figure.Segment(at(0, 0), at(0, 10)), withAxis = true).kinds())
        assertEquals(emptyList(), suggested(level))
        assertEquals(emptyList(), suggested(Figure.Segment(at(0, 0), at(10, 10)), withAxis = true))
    }

    @Test
    fun centresAreBound() {
        val circle = bench.circle(at(0, 0), 5)
        val line = bench.line(at(20, 0), at(30, 0))
        assertOne(Constraint.Kind.CONCENTRIC, listOf(circle.whole, drawn.whole), false, Figure.Circle(at(0, 0), 8 * MM))
        assertOne(Constraint.Kind.COINCIDENT, listOf(drawn.center, line.end), false, Figure.Circle(at(30, 0), 2 * MM))
        assertOne(Constraint.Kind.POINT_ON_LINE, listOf(drawn.center, line.whole), false, Figure.Circle(at(23, 0), 2 * MM))
    }

    @Test
    fun otherLayersDoNotCount() {
        val fab = bench.line(at(-0.5, -1), at(0.5, -1))
        bench.change(fab) { (it as BoardShape).copy(layer = Layer.BACK_FABRICATION) }
        val courtyard = bench.line(at(-0.9, -1.1), at(-0.9, 1.1))
        bench.change(courtyard) { (it as BoardShape).copy(layer = Layer.FRONT_COURTYARD) }
        val (constraint, _) = suggested(Figure.Segment(at(-0.9, -1.1), at(0.9, -1.1)), layer = Layer.FRONT_COURTYARD).single()
        assertEquals(Constraint.Kind.COINCIDENT, constraint.kind)
        assertEquals(listOf(drawn.start, courtyard.start), constraint.members)
    }
}
