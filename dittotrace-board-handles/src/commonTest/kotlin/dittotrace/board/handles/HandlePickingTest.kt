package dittotrace.board.handles

import dittotrace.board.BoardItem
import dittotrace.board.Constraint
import dittotrace.board.Generator
import dittotrace.drawing.Figure
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.corners
import dittotrace.handles.HandleId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HandlePickingTest {
    private val bench = Bench()
    private val corner = listOf(at(0, 0), at(100, 0), at(100, 100))
    private val zone = bench.zone(corner)
    private val picks = List(3) { PickedHandle(bench.handle(zone), HandleId(it)) }

    private fun area(box: Box) = outlineOf(box.corners().toList())

    private fun picked(area: Box) = bench.board.handlesIn(area(area), listOf(bench.handle(zone)))

    private fun ids(item: BoardItem) = item.pickableHandles().map { it.id }

    @Test
    fun cornersAndSidesOfOutlinesArePicked() {
        val outline = List(3) { HandleId(it) } + List(3) { HandleId(it, isSide = true) }
        val path = mapOf("outline" to Generator.Path(outlineOf(corner)))
        assertEquals(outline, ids(zone))
        assertEquals(outline, ids(bench.polygon(corner)))
        assertEquals(outline, ids(bench.generator(Generator.VIA_STITCH, path)))
        assertTrue(ids(bench.generator(Generator.TUNING_PATTERN, path)).isEmpty())
        assertTrue(ids(bench.arc(at(0, 0), at(50, 50), at(100, 0))).isEmpty())
    }

    @Test
    fun whatMovesTheWholeOrSetsASizeIsNotPicked() {
        assertEquals(List(4) { HandleId(it) }, ids(bench.shape(Figure.Rectangle(at(0, 0), at(100, 100)))).filter { !it.isSide })
        val ellipse = bench.shape(Figure.Ellipse(Point.ZERO, 20 * MM, 12 * MM))
        assertEquals(listOf(HandleId(1), HandleId(2)), ids(ellipse))
        val line = bench.line(at(0, 0), at(100, 0))
        bench.constrain(Constraint.Kind.HORIZONTAL, Constraint.Member(line.id))
        assertEquals(listOf(HandleId(0), HandleId(1)), ids(line))
    }

    @Test
    fun aClickReplacesTheChoiceOrChangesIt() {
        val (a, b, c) = picks
        assertEquals(setOf(c), setOf(a, b).afterClick(c, adds = false))
        assertEquals(setOf(b), setOf(a, b).afterClick(b, adds = false))
        assertEquals(setOf(a, b), setOf(a).afterClick(b, adds = true))
        assertEquals(setOf(b), setOf(a, b).afterClick(a, adds = true))
    }

    @Test
    fun anAreaPicksTheCornersInItAndOnItsEdge() {
        val triangle = outlineOf(listOf(at(-20, -20), at(200, -20), at(-20, 200)))
        assertEquals(picks.take(2).toSet(), bench.board.handlesIn(triangle, listOf(bench.handle(zone))))
        val arc = bench.arc(at(0, 0), at(50, 50), at(100, 0))
        val whole = area(Box(-10_000, -10_000, 200_000, 200_000))
        assertEquals(picks.toSet(), bench.board.handlesIn(whole, listOf(bench.handle(zone), bench.handle(arc))))
        assertEquals(picks.take(2).toSet(), picked(Box(-10_000, -10_000, 100_000, 50_000)))
    }

    @Test
    fun anAreaDoesNotPickSidesAndCanPickNothing() {
        assertTrue(picked(Box(40_000, -10_000, 60_000, 10_000)).isEmpty())
        assertTrue(picked(Box(500_000, 500_000, 600_000, 600_000)).isEmpty())
        val line = outlineOf(listOf(at(-10, -10), at(200, 200)))
        assertTrue(bench.board.handlesIn(line, listOf(bench.handle(zone))).isEmpty())
    }
}
