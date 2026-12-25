package dittotrace.geometry

import dittotrace.maths.cos
import dittotrace.maths.rounded
import dittotrace.maths.sin
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PolylineArcEditTest {
    private val shapes = SlcCases()
    private val circle1Arc = shapes.circle1Arc
    private val circle2Arcs = shapes.circle2Arcs

    @Test
    fun setPointOnSharedArcEnd() {
        for (shared in mutableListOf(0, circle2Arcs.size / 2)) {
            val chain = circle2Arcs.copy()
            assertTrue(chain.isSharedPoint(shared))
            chain.setPoint(shared, chain[shared] + Point(20000, 0))
            assertTrue(chain.areArcsInPlace())
            assertEquals(0, chain.arcs.size)
        }
    }

    @Test
    fun splitArcOnItsFirstSegment() {
        fun mm(x: Double, y: Double) = Point((x * 1e6).rounded(), (y * 1e6).rounded())
        val outline = Polyline()
        outline.add(mm(-6.5, 0.0))
        outline.add(mm(6.5, 0.0))
        outline.add(Arc(mm(6.5, -2.4), mm(6.412132, -2.612132), mm(6.2, -2.7)))
        outline.add(Arc(mm(-6.2, -2.7), mm(-6.412132, -2.612132), mm(-6.5, -2.4)))
        outline.isClosed = true
        val start = outline.indexOf(mm(6.5, -2.4))
        assertTrue(start >= 0 && outline.isArcStart(start))
        fun between(chain: Polyline, index: Int) = (chain[index] + chain[index + 1]) / 2
        val inserted = outline.copy()
        inserted.insert(start + 1, between(outline, start))
        val removed = outline.copy()
        removed.remove(start + 1)
        val oneSegment = outline.copy()
        oneSegment.insert(start + 2, between(outline, start + 1))
        oneSegment.insert(start + 1, between(outline, start))
        for ((name, chain) in listOf(Pair("insert", inserted), Pair("remove", removed), Pair("one segment", oneSegment))) {
            assertTrue(chain.areArcsInPlace(), name)
            assertEquals(2, chain.arcs.size)
            for (ii in 0 until chain.arcs.size) {
                assertNotEquals(chain.arcs[ii].end, chain.arcs[ii].start)
            }
        }
    }

    @Test
    fun insertIntoArcOfClosedChain() {
        val n = circle2Arcs.size
        assertTrue(circle2Arcs.isClosed && circle2Arcs.isSharedPoint(0))
        for (index in mutableListOf(n / 4, 3 * n / 4)) {
            val chain = circle2Arcs.copy()
            chain.insert(index, (chain[index - 1] + chain[index]) / 2)
            assertTrue(chain.areArcsInPlace())
            assertEquals(3, chain.arcs.size)
        }
    }

    @Test
    fun closingArcLosesSharedIndex0() {
        val n = circle2Arcs.size
        assertTrue(circle2Arcs.isClosed && circle2Arcs.isSharedPoint(0))
        fun between(chain: Polyline, a: Int, b: Int) = (chain[a] + chain[b]) / 2
        val moved = circle2Arcs.copy()
        moved.setPoint(n / 4, moved[n / 4] + Point(20000, 0))
        val closingSegment = circle2Arcs.copy()
        closingSegment.insert(0, between(circle2Arcs, n - 1, 0))
        val firstSegment = circle2Arcs.copy()
        firstSegment.insert(1, between(circle2Arcs, 0, 1))
        val circle = circle1Arc.copy()
        circle.insert(0, between(circle1Arc, circle1Arc.size - 1, 0))
        for ((name, chain, arcs) in listOf(
            Triple("move", moved, 0),
            Triple("closing segment", closingSegment, 1),
            Triple("first segment", firstSegment, 1),
            Triple("full circle", circle, 0),
        )) {
            assertTrue(chain.areArcsInPlace(), name)
            assertEquals(arcs, chain.arcs.size)
        }
    }

    @Test
    fun moveCornerOfOneSegmentClosingArc() {
        fun mm(x: Double, y: Double) = Point((x * 1e6).rounded(), (y * 1e6).rounded())
        val chain = Polyline()
        chain.add(mm(0.0, 0.0))
        chain.add(Arc(mm(2.0, 0.0), mm(3.0, 1.0), mm(2.0, 2.0)))
        chain.add(Arc(mm(2.0, 2.0), mm(0.0, 2.0), mm(0.0, 0.0)))
        chain.isClosed = true
        chain.insert(5, (chain[4] + chain[5]) / 2)
        val last = chain.size - 1
        chain.insert(last, (chain[last - 1] + chain[last]) / 2)
        val corner = chain.indexOf(mm(2.0, 2.0))
        assertTrue(corner >= 0 && chain.isSharedPoint(corner))
        assertEquals(4, chain.arcs.size)
        chain.setPoint(corner, mm(2.1, 2.0))
        assertTrue(chain.areArcsInPlace())
        assertEquals(2, chain.arcs.size)
    }

    @Test
    fun editFullCircle() {
        val n = circle1Arc.size
        for (index in mutableListOf(0, 1, 2, n / 2, n - 1)) {
            run {
                var chain = circle1Arc.copy()
                val prev = if (index == 0) n - 1 else index - 1
                chain.insert(index, (chain[prev] + chain[index]) / 2)
                assertTrue(chain.areArcsInPlace())
                assertEquals(0, chain.arcs.size)
            }
            run {
                var chain = circle1Arc.copy()
                chain.remove(index)
                assertTrue(chain.areArcsInPlace())
                assertEquals(0, chain.arcs.size)
            }
        }
        run {
            var chain = circle1Arc.copy()
            chain.isClosed = false
            val last = chain.size - 1
            assertTrue(chain.isArcEnd(last))
            chain.insert(last, (chain[last - 1] + chain[last]) / 2)
            assertTrue(chain.areArcsInPlace())
            assertEquals(0, chain.arcs.size)
        }
    }

    @Test
    fun splitArcPiecesHoldTheirPoints() {
        fun mm(x: Double, y: Double) = Point((x * 1e6).rounded(), (y * 1e6).rounded())
        fun insertBefore(chain: Polyline, index: Int): Polyline {
            chain.insert(index, (chain[index - 1] + chain[index]) / 2)
            return chain
        }
        val loops = Polyline()
        loops.add(Arc(mm(0.0, 0.0), mm(4.0, 4.0), mm(8.0, 0.0)))
        loops.add(Arc(mm(8.0, 0.0), mm(4.0, -4.0), mm(0.0, 0.0)))
        loops.isClosed = true
        val secondStart = loops.indexOf(mm(8.0, 0.0))
        assertTrue(loops.isSharedPoint(secondStart))
        val step = PI / 180
        val longArc = Polyline()
        longArc.add(Arc(mm(1.0, 0.0), mm(1.009, 0.0087), mm(cos(step), sin(step))))
        longArc.add(Arc(mm(cos(step), sin(step)), mm(-1.0, 0.0087), mm(1.0, 0.0)))
        longArc.isClosed = true
        val fine = Polyline()
        fine.add(Arc(Point(25000, 0), Point(-24148, 6470), Point(21651, -12500)))
        fine.isClosed = true
        assertEquals(Point(19652, -15551), (fine[10] + fine[11]) / 2)
        for ((name, chain) in listOf(
            Pair("one segment piece", insertBefore(loops, secondStart + 2)),
            Pair(
                "near full piece",
                insertBefore(
                    longArc,
                    longArc.size - 1,
                ),
            ),
            Pair("fine piece", insertBefore(fine, 11)),
        )) {
            assertTrue(chain.areArcsInPlace(), name)
            for (ii in 0 until chain.size) {
                for (arc in listOf(chain.mark(ii).x, chain.mark(ii).y).filter { it >= 0 }) {
                    val piece = chain.arcs[arc]
                    val dist = (chain[ii] - piece.center).length.toDouble()
                    assertTrue(abs(dist - piece.radius) <= 1_000)
                }
            }
        }
    }

    @Test
    fun removeVertexSharedByTwoArcs() {
        val n = circle2Arcs.size
        for (index in mutableListOf(0, n / 2)) {
            assertTrue(circle2Arcs.isSharedPoint(index))
            val poly = PolygonSet()
            poly.addOutline(circle2Arcs.copy())
            poly.removeCorner(index)
            val chain = poly.outline(0)
            assertTrue(chain.areArcsInPlace())
            assertEquals(n - 1, chain.size)
            assertTrue(chain.indexOf(circle2Arcs[index]) < 0)
        }
    }
}
