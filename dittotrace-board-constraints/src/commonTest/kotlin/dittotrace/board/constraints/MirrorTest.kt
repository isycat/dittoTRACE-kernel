package dittotrace.board.constraints

import dittotrace.board.BoardDrawing
import dittotrace.board.BoardShape
import dittotrace.board.editing.withMirrored
import dittotrace.drawing.Figure
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MirrorTest {
    @Test
    fun arcsKeepTheirShapeInAMirroredDrawing() {
        val board = kicadBoard("issue25626/constraints")
        val shapes = board.all<BoardShape>()
        val arcs = shapes.filter { it.figure is Figure.Arc }
        assertEquals(6, arcs.size)
        val mirrored = board.withMirrored(
            board.all<BoardDrawing>().map { it.id },
            Segment(Point(100_000_000, 0), Point(100_000_000, 1000)),
        )
        assertEquals(emptySet(), mirrored.left)
        val met = Bench(mirrored.board.withShapesMet(shapes.map { it.id }).board)
        for (arc in arcs) {
            val before = arc.figure as Figure.Arc
            val after = met.item<BoardShape>(arc.id).figure as Figure.Arc
            assertTrue(abs((before.end - before.start).length - (after.end - after.start).length) < 100_000)
            assertTrue(abs(before.radius - after.radius) < 100_000)
        }
    }
}
