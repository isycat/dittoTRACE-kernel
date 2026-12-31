package dittotrace.board.handles

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.board.Footprint
import dittotrace.board.Generator
import dittotrace.board.ItemKey
import dittotrace.board.TrackSegment
import dittotrace.board.Zone
import dittotrace.drawing.Figure
import dittotrace.geometry.Point
import dittotrace.geometry.toList
import dittotrace.handles.HandleId
import dittotrace.model.Layer
import dittotrace.model.Uuid
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BlockDragTest {
    private val bench = Bench()

    private fun start(items: List<BoardItem>, picked: Set<PickedHandle> = emptySet(), options: BlockOptions = BlockOptions()) =
        BlockDrag.start(bench.book(), items.map(bench::key), picked, Point.ZERO, options)

    private fun drag(items: List<BoardItem>, picked: Set<PickedHandle> = emptySet(), options: BlockOptions = BlockOptions()) =
        assertNotNull(start(items, picked, options).drag)

    private fun pick(item: BoardItem, index: Int, isSide: Boolean = false) = PickedHandle(bench.handle(item), HandleId(index, isSide))

    private inline fun <reified T : BoardItem> Board.now(item: T) = items[bench.handle(item)] as T

    private fun Board.line(item: BoardShape) = now(item).figure as Figure.Segment

    private fun corners(zone: Zone) = checkNotNull(zone.outline).outline.points.toList()

    @Test
    fun oneWayMovesEverything() {
        val line = bench.line(at(500, 500), at(700, 500))
        val zone = bench.zone(SQUARE)
        val whole = bench.zone(SQUARE.map { it + at(1000, 0) })
        val drag = drag(listOf(line, zone, whole), setOf(pick(zone, 2)))
        for (way in listOf(at(400, -30), Point(501, 77))) {
            val board = assertNotNull(drag.moveBy(way).board)
            assertEquals(Figure.Segment(at(500, 500) + way, at(700, 500) + way), board.line(line))
            assertEquals(SQUARE.mapIndexed { i, p -> if (i == 2) p + way else p }, corners(board.now(zone)))
            assertEquals(SQUARE.map { it + at(1000, 0) + way }, corners(board.now(whole)))
        }
        assertEquals(corners(assertNotNull(drag.moveBy(Point.ZERO).board).now(zone)), SQUARE)
    }

    @Test
    fun linesThatJoinTheBlockStretch() {
        val line = bench.line(at(0, 0), at(100, 0))
        val next = bench.line(at(100, 0), at(300, 0))
        val arc = bench.arc(at(0, 0), at(-50, 50), at(-100, 0))
        val behind = bench.line(at(-100, 0), at(-100, 500))
        val board = assertNotNull(drag(listOf(line)).finish(at(10, 20)).board)
        assertEquals(Figure.Segment(at(110, 20), at(300, 0)), board.line(next))
        assertEquals((arc.figure as Figure.Arc).start + at(10, 20), (board.now(arc).figure as Figure.Arc).start)
        assertEquals(Figure.Segment(at(-90, 20), at(-100, 500)), board.line(behind))
    }

    @Test
    fun lockedNeighboursStopTheBlockUnlessTheyMayMove() {
        val line = bench.line(at(0, 0), at(100, 0))
        val next = bench.change(bench.line(at(100, 0), at(300, 0))) { it.copy(isLocked = true) }
        val refused = start(listOf(line))
        assertEquals(BlockRefusal.NEIGHBOUR_LOCKED to bench.key(next), refused.refusal to refused.inTheWay)
        val drag = drag(listOf(line), options = BlockOptions(movesLocked = true))
        assertEquals(at(100, 10), assertNotNull(drag.finish(at(0, 10)).board).line(next).start)
    }

    @Test
    fun aLockedArcBetweenLinesStopsTheBlock() {
        val line = bench.line(at(-100, 0), at(0, 0))
        val arc = bench.change(bench.arc(at(0, 0), Point(70_711, 29_289), at(100, 100))) { it.copy(isLocked = true) }
        bench.line(at(100, 100), at(100, 400))
        val refused = start(listOf(line))
        assertEquals(BlockRefusal.NEIGHBOUR_LOCKED to bench.key(arc), refused.refusal to refused.inTheWay)
    }

    @Test
    fun whatCanNotBeDraggedIsRefused() {
        val locked = bench.change(bench.zone(SQUARE)) { it.copy(isLocked = true) }
        assertEquals(BlockRefusal.LOCKED, start(listOf(locked)).refusal)
        assertEquals(BlockRefusal.NOT_DRAGGABLE, start(listOf(bench.generator("future_generator"))).refusal)
        assertEquals(BlockRefusal.NOTHING_THERE, start(emptyList()).refusal)
        assertNull(start(listOf(locked)).drag)
    }

    @Test
    fun aBrokenZoneIsRefusedAtTheEnd() {
        val zone = bench.zone(SQUARE)
        val drag = drag(listOf(zone), setOf(pick(zone, 0)))
        assertNotNull(drag.moveBy(at(150, 50)).board)
        val refused = drag.finish(at(150, 50))
        assertEquals(BlockRefusal.BREAKS_ZONE to null, refused.refusal to refused.board)
        assertNull(drag.finish(at(20, 20)).refusal)
    }

    @Test
    fun tracksAreRoutedAfterTheirFootprint() {
        val footprint = bench.footprint(listOf(Point.ZERO))
        val track = bench.track(Point.ZERO, Point(5 * MM, 0))
        val line = bench.line(Point(0, 9 * MM), Point(MM, 9 * MM))
        val drag = drag(listOf(footprint, line))
        assertNotNull(drag.router)
        val way = Point(0, -2 * MM)
        drag.moveBy(at(300, 300))
        val board = assertNotNull(drag.finish(way).board)
        assertEquals(way, board.now(footprint).at)
        assertEquals(Point(0, 7 * MM), board.line(line).start)
        val tracks = board.all<TrackSegment>()
        assertTrue(tracks.any { way in listOf(it.start, it.end) } && tracks.any { track.end in listOf(it.start, it.end) })
    }

    @Test
    fun aFootprintThatIsEditedHasNoRouter() {
        val line = bench.line(at(0, 0), at(100, 0))
        val drag = drag(listOf(line), options = BlockOptions(isInEditor = true))
        assertNull(drag.router)
        assertEquals(at(3, 4), assertNotNull(drag.finish(at(3, 4)).board).line(line).start)
    }

    @Test
    fun partsOfFootprintsMoveInTheFootprint() {
        val inner = Bench().line(at(0, 0), at(100, 0)).copy(id = Uuid(9, 9))
        val footprint = bench.footprint(emptyList(), listOf(inner), at(1000, 0))
        val key = ItemKey(bench.handle(footprint), ItemKey.Part.DRAWING, 0)
        val drag = assertNotNull(BlockDrag.start(bench.book(), listOf(key), emptySet(), Point.ZERO).drag)
        val moved: Footprint = assertNotNull(drag.finish(at(5, 6)).board).now(footprint)
        assertEquals(at(1000, 0), moved.at)
        assertEquals(Figure.Segment(at(5, 6), at(105, 6)), (moved.drawings[0] as BoardShape).figure)
    }

    @Test
    fun constraintsHoldWhileABlockMoves() {
        val line = bench.line(at(0, 0), at(1000, 0))
        val other = bench.line(at(3000, 0), at(3000, 1000))
        bench.constrain(Constraint.Kind.HORIZONTAL, Constraint.Member(line.id))
        val ends = listOf(Constraint.Member(line.id, Constraint.Anchor.END), Constraint.Member(other.id, Constraint.Anchor.START))
        bench.constrain(Constraint.Kind.HORIZONTAL, ends[0], ends[1])
        val board = assertNotNull(drag(listOf(line)).finish(at(100, 200)).board)
        assertTrue((board.line(line).start - at(100, 200)).length <= 5000)
        assertTrue(abs(board.line(other).start.y - board.line(line).end.y) <= 5000)
    }

    @Test
    fun aBlockHeldInPlaceIsRefused() {
        val line = bench.line(at(0, 0), at(1000, 0))
        bench.constrain(Constraint.Kind.FIXED_POSITION, Constraint.Member(line.id, Constraint.Anchor.START))
        assertEquals(BlockRefusal.CONSTRAINED, drag(listOf(line)).finish(at(100, 200)).refusal)
    }

    @Test
    fun aStitchedAreaMovesByItsCorners() {
        val area = bench.generator(Generator.VIA_STITCH, mapOf("outline" to Generator.Path(outlineOf(SQUARE))))
        val board = assertNotNull(drag(listOf(area), setOf(pick(area, 0, isSide = true))).finish(at(7, 5)).board)
        val outline = assertNotNull(board.now(area).handles()).all.filter { !it.id.isSide }.map { it.at }
        assertEquals(listOf(at(0, 5), at(100, 5), at(100, 100), at(0, 100)), outline)
    }

    @Test
    fun edgesOfTheBoardStayClosed() {
        val edge = SQUARE.indices.map { bench.line(SQUARE[it] * 100, SQUARE[(it + 1) % 4] * 100, Layer.EDGE_CUTS) }
        val drag = drag(listOf(edge[0]))
        val board = assertNotNull(drag.finish(at(0, 50)).board)
        assertEquals(Figure.Segment(at(10_000, 50), at(10_000, 10_000)), board.line(edge[1]))
    }
}
