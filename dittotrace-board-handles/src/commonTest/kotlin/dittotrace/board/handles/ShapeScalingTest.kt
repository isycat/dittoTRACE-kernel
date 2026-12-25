package dittotrace.board.handles

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.drawing.Figure
import dittotrace.geometry.Point
import dittotrace.handles.HandleId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShapeScalingTest {
    private val bench = Bench()
    private val line = bench.line(at(0, 0), at(1000, 0))
    private val circle = bench.shape(Figure.Circle(at(500, 990), at(500, 490)))

    private fun scaling() = ShapeScaling.of(bench.view(), listOf(line, circle).map(bench::handle))

    private fun Board.shape(shape: BoardShape) = items[bench.handle(shape)] as BoardShape

    @Test
    fun shapesGrowFromTheirMiddle() {
        val scaling = assertNotNull(scaling())
        val (corner, middle) = scaling.handles[2].at to scaling.handles[4].at
        val twice = scaling.dragTo(HandleId(2), corner + (corner - scaling.handles[0].at))
        val figure = twice.shape(line).figure as Figure.Segment
        assertEquals(listOf(at(0, 0), at(1000, 0)).map { middle + (it - middle) * 2 }, listOf(figure.start, figure.end))
        assertEquals(line.graphic.stroke.width * 2, twice.shape(line).graphic.stroke.width)
        assertEquals(1_000_000, (twice.shape(circle).figure as Figure.Circle).radius)
        val least = scaling.dragTo(HandleId(0), at(9000, 9000)).shape(circle).figure as Figure.Circle
        assertTrue(least.radius in 5000..15_000, "${least.radius}")
    }

    @Test
    fun theMiddleMovesThem() {
        val scaling = assertNotNull(scaling())
        val moved = scaling.dragTo(HandleId(4), scaling.handles[4].at + at(30, -20))
        assertEquals(Figure.Segment(at(30, -20), at(1030, -20)), moved.shape(line).figure)
    }

    @Test
    fun aHeldPointStays() {
        bench.constrain(Constraint.Kind.FIXED_POSITION, Constraint.Member(line.id, Constraint.Anchor.START))
        val scaling = assertNotNull(scaling())
        assertEquals(bench.board, scaling.dragTo(HandleId(4), Point.ZERO))
        val corner = scaling.handles[2].at
        assertEquals(Figure.Segment(at(0, 0), at(3000, 0)), scaling.dragTo(HandleId(2), corner * 3).shape(line).figure)
        assertEquals(bench.board, scaling.dragTo(HandleId(0), at(-100, -100)))
        bench.constrain(Constraint.Kind.FIXED_POSITION, Constraint.Member(line.id, Constraint.Anchor.END))
        assertNull(scaling())
    }

    @Test
    fun onlyShapesAreScaled() {
        val group = bench.group(listOf(line, circle))
        assertEquals(5, assertNotNull(ShapeScaling.of(bench.view(), listOf(bench.handle(group)))).handles.size)
        val track = bench.track(at(0, 0), at(10, 10))
        assertNull(ShapeScaling.of(bench.view(), listOf(line, track).map(bench::handle)))
        assertNull(ShapeScaling.of(bench.view(), listOf(bench.handle(line))))
    }
}
