package dittotrace.board.handles

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.Zone
import dittotrace.board.moved
import dittotrace.drawing.Figure
import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.model.Layer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BlockCheckTest {
    private val bench = Bench()
    private val hole = listOf(at(30, 30), at(70, 30), at(70, 70), at(30, 70))

    private fun Board.with(zone: Zone, vararg contours: List<Point>) =
        edited { set(bench.handle(zone), zone.copy(outline = Polygon(contours.mapTo(mutableListOf(), ::outlineOf)))) }

    private fun fault(zone: Zone, after: Board) = BlockCheck(bench.board, listOf(bench.handle(zone))).fault(after)

    private fun edge(from: Point, to: Point) = bench.line(from, to, Layer.EDGE_CUTS)

    private fun closedEdge(): BoardShape {
        val first = edge(at(0, 0), at(1000, 0))
        edge(at(1000, 0), at(1000, 1000))
        edge(at(1000, 1000), at(0, 1000))
        edge(at(0, 1000), at(0, 0))
        return first
    }

    private fun Board.withStart(line: BoardShape, start: Point): Board {
        val figure = (line.figure as Figure.Segment).copy(start = start)
        return edited { set(bench.handle(line), line.copy(graphic = line.graphic.copy(figure = figure))) }
    }

    @Test
    fun aZoneMayNotCrossItself() {
        val zone = bench.zone(SQUARE)
        assertEquals(BlockRefusal.BREAKS_ZONE, fault(zone, bench.board.with(zone, listOf(at(0, 0), at(100, 0), at(0, 100), at(100, 100)))))
        assertNull(fault(zone, bench.board))
        assertNull(fault(zone, bench.board.with(zone, SQUARE.map { it + at(5, 5) })))
        assertEquals(BlockRefusal.BREAKS_ZONE, fault(zone, bench.board.with(zone, SQUARE.take(2))))
    }

    @Test
    fun theHolesOfAZoneStayInside() {
        val zone = bench.zone(SQUARE, hole)
        assertNull(fault(zone, bench.board.edited { set(bench.handle(zone), zone.moved(at(5, 5))) }))
        val dented = SQUARE.toMutableList().also { it[2] = at(40, 40) }
        assertEquals(BlockRefusal.BREAKS_ZONE, fault(zone, bench.board.with(zone, dented, hole)))
        assertEquals(BlockRefusal.BREAKS_ZONE, fault(zone, bench.board.with(zone, SQUARE, hole.map { it + at(200, 0) })))
    }

    @Test
    fun aZoneThatWasBrokenMayStaySo() {
        val zone = bench.zone(listOf(at(0, 0), at(100, 0), at(0, 100), at(100, 100)))
        assertNull(fault(zone, bench.board.edited { set(bench.handle(zone), zone.moved(at(5, 5))) }))
    }

    @Test
    fun theEdgeOfTheBoardStaysClosed() {
        val line = closedEdge()
        val open = bench.board.withStart(line, at(500, 500))
        val check = BlockCheck(bench.board, listOf(bench.handle(line)))
        assertEquals(BlockRefusal.BREAKS_OUTLINE, check.fault(open))
        assertNull(check.fault(bench.board))
        assertNull(BlockCheck(bench.board, listOf(bench.handle(line)), isInEditor = true).fault(open))
        val zone = bench.zone(SQUARE)
        assertNull(BlockCheck(bench.board, listOf(bench.handle(zone))).fault(bench.board.withStart(line, at(500, 500))))
    }

    @Test
    fun anEdgeThatWasOpenMayStaySo() {
        edge(at(0, 0), at(1000, 0))
        edge(at(1000, 0), at(1000, 1000))
        val line = edge(at(1000, 1000), at(0, 1000))
        assertNull(BlockCheck(bench.board, listOf(bench.handle(line))).fault(bench.board.withStart(line, at(400, 700))))
    }
}
