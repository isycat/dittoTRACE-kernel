package dittotrace.geometry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PolylineSelfCrossingTest {
    @Test
    fun selfIntersectingNoIntersectionOpenChain() {
        val chain = polyline(listOf(Point(0, 0), Point(1000, 0), Point(2000, 1000), Point(3000, 0)))
        assertNull(chain.selfCrossing())
    }

    @Test
    fun selfIntersectingNoIntersectionClosedChain() {
        val chain = polyline(listOf(Point(0, 0), Point(10000, 0), Point(10000, 10000), Point(0, 10000)))
        chain.isClosed = true
        assertNull(chain.selfCrossing())
    }

    @Test
    fun selfIntersectingCrossingSegments() {
        val chain = polyline(listOf(Point(0, 0), Point(10000, 10000), Point(10000, 0), Point(0, 10000)))
        val result = chain.selfCrossing()
        assertNotNull(result)
        assertEquals(0, result.ours)
        assertEquals(2, result.theirs)
    }

    @Test
    fun selfIntersectingClosedFigureEight() {
        val chain = polyline(listOf(Point(0, 0), Point(10000, 10000), Point(10000, 0), Point(0, 10000)))
        chain.isClosed = true
        assertTrue((chain.selfCrossing() != null))
    }

    @Test
    fun selfIntersectingVertexOnSegment() {
        val chain = polyline(listOf(Point(0, 0), Point(20000, 0), Point(20000, 10000), Point(10000, 0), Point(10000, -10000)))
        val result = chain.selfCrossing()
        assertNotNull(result)
        assertEquals(10000, result.at.x)
        assertEquals(0, result.at.y)
    }

    @Test
    fun selfIntersectingTwoSegments() {
        val chain = polyline(listOf(Point(0, 0), Point(10000, 0)))
        assertNull(chain.selfCrossing())
    }

    @Test
    fun selfIntersectingSinglePoint() {
        val chain = Polyline()
        chain.add(Point(0, 0))
        assertNull(chain.selfCrossing())
    }

    @Test
    fun selfIntersectingAdjacentSegmentsIgnored() {
        val chain = polyline(listOf(Point(0, 0), Point(5000, 10000), Point(10000, 0), Point(15000, 10000), Point(20000, 0)))
        assertNull(chain.selfCrossing())
    }

    @Test
    fun selfIntersectingClosedTriangle() {
        val chain = polyline(listOf(Point(0, 0), Point(10000, 0), Point(5000, 10000)))
        chain.isClosed = true
        assertNull(chain.selfCrossing())
    }

    @Test
    fun selfIntersectingClosedLastFirstNotFalsePositive() {
        val chain = polyline(listOf(Point(0, 0), Point(10000, 0), Point(10000, 10000), Point(0, 10000)))
        chain.isClosed = true
        assertNull(chain.selfCrossing())
    }

    @Test
    fun selfIntersectingSpatiallyDistant() {
        val chain =
            polyline(
                listOf(
                    Point(0, 0),
                    Point(1000, 0),
                    Point(1000, 1000000),
                    Point(2000, 1000000),
                    Point(2000, 2000000),
                    Point(3000, 2000000),
                ),
            )
        assertNull(chain.selfCrossing())
    }

    @Test
    fun selfIntersectingLargeNonIntersecting() {
        val chain = Polyline()
        for (i in 0 until 200) {
            chain.add(Point(i * 1000, (i % 2) * 5000))
        }
        assertNull(chain.selfCrossing())
    }

    @Test
    fun selfIntersectingLargeWithCrossing() {
        val chain = Polyline()
        for (i in 0 until 50) {
            chain.add(Point(i * 1000, 0))
        }
        chain.add(Point(5000, 10000))
        chain.add(Point(5000, -10000))
        assertTrue((chain.selfCrossing() != null))
    }
}
