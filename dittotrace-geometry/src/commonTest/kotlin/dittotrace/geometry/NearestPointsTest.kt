package dittotrace.geometry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NearestPointsTest {
    private fun rectangle(from: Point, to: Point) = Rectangle(from, to - from)

    private fun Shape.nearest(other: Shape): NearestPair = checkNotNull(nearestPoints(other))

    @Test
    fun nearestPointsCircleToCircleSeparate() {
        val circleA = Disc(Point(0, 0), 5)
        val circleB = Disc(Point(20, 0), 5)
        val pair = circleA.nearest(circleB)
        assertEquals(Point(5, 0), pair.first)
        assertEquals(Point(15, 0), pair.second)
    }

    @Test
    fun nearestPointsCircleToCircleConcentric() {
        val circleA = Disc(Point(0, 0), 5)
        val circleB = Disc(Point(0, 0), 10)
        val pair = circleA.nearest(circleB)
        assertEquals(Point(5, 0), pair.first)
        assertEquals(Point(10, 0), pair.second)
    }

    @Test
    fun nearestPointsCircleToCircleOverlapping() {
        val circleA = Disc(Point(0, 0), 5)
        val circleB = Disc(Point(6, 0), 5)
        val pair = circleA.nearest(circleB)
        assertEquals(Point(5, 0), pair.first)
        assertEquals(Point(1, 0), pair.second)
    }

    @Test
    fun nearestPointsCircleToRectOutside() {
        val circle = Disc(Point(-10, 5), 3)
        val rect = rectangle(Point(0, 0), Point(10, 10))
        val pair = circle.nearest(rect)
        assertEquals(Point(-7, 5), pair.first)
        assertEquals(Point(0, 5), pair.second)
    }

    @Test
    fun nearestPointsCircleToRectInside() {
        val circle = Disc(Point(5, 5), 2)
        val rect = rectangle(Point(0, 0), Point(10, 10))
        val pair = circle.nearest(rect)
        assertEquals(Point(3, 5), pair.first)
        assertEquals(Point(0, 5), pair.second)
    }

    @Test
    fun nearestPointsCircleToSegment() {
        val circle = Disc(Point(0, 5), 2)
        val segment = ThickSegment(Point(-5, 0), Point(5, 0))
        val pair = circle.nearest(segment)
        assertEquals(Point(0, 3), pair.first)
        assertEquals(Point(0, 0), pair.second)
    }

    @Test
    fun nearestPointsCircleToSegmentCenterOnSegment() {
        val circle = Disc(Point(0, 0), 3)
        val segment = ThickSegment(Point(-5, 0), Point(5, 0))
        val pair = circle.nearest(segment)
        assertEquals(Point(0, 3), pair.first)
        assertEquals(Point(0, 0), pair.second)
    }

    @Test
    fun nearestPointsRectToRectSeparate() {
        val rectA = rectangle(Point(0, 0), Point(5, 5))
        val rectB = rectangle(Point(10, 0), Point(25, 25))
        val pair = rectA.nearest(rectB)
        assertEquals(Point(5, 0), pair.first)
        assertEquals(Point(10, 0), pair.second)
    }

    @Test
    fun nearestPointsRectToRectCorner() {
        val rectA = rectangle(Point(0, 0), Point(5, 5))
        val rectB = rectangle(Point(7, 7), Point(25, 25))
        val pair = rectA.nearest(rectB)
        assertEquals(Point(5, 5), pair.first)
        assertEquals(Point(7, 7), pair.second)
    }

    @Test
    fun nearestPointsLineChainToLineChain() {
        val chainA = polylineOf(0 to 0, 10 to 0, 10 to 10)
        val chainB = polylineOf(5 to 5, 15 to 5)
        val pair = chainA.nearest(chainB)
        assertEquals(Point(10, 5), pair.first)
        assertEquals(Point(10, 5), pair.second)
    }

    @Test
    fun nearestPointsLineChainWithArc() {
        val chainA = polylineOf(0 to 0, 10 to 0)
        val chainB = Polyline()
        chainB.add(Arc(Point(5, 10), Point(10, 5), Point(15, 10)))
        val pair = chainA.nearest(chainB)
        assertEquals(Point(10, 0), pair.first)
        assertEquals(Point(10, 10), pair.second)
    }

    @Test
    fun nearestPointsArcToArc() {
        val arcA = Arc(Point(0, 0), Point(5, 5), Point(10, 0))
        val arcB = Arc(Point(15, 0), Point(20, 5), Point(25, 0))
        val pair = arcA.nearest(arcB)
        assertTrue(pair.first.x <= 10 && pair.first.x >= 0)
        assertTrue(pair.second.x >= 15 && pair.second.x <= 25)
    }

    @Test
    fun nearestPointsArcToCircle() {
        val arc = Arc(Point(0, 0), Point(5, 5), Point(10, 0))
        val circle = Disc(Point(5, 10), 3)
        val pair = arc.nearest(circle)
        assertTrue(pair.first.y >= 0)
        assertEquals(Point(5, 7), pair.second)
    }

    @Test
    fun nearestPointsSegmentToSegment() {
        val segA = ThickSegment(Segment(Point(0, 0), Point(10, 0)), 2)
        val segB = ThickSegment(Segment(Point(5, 5), Point(5, 15)), 2)
        val pair = segA.nearest(segB)
        assertEquals(Point(5, 1), pair.first)
        assertEquals(Point(5, 4), pair.second)
    }

    @Test
    fun nearestPointsSegmentToCircle() {
        val segment = ThickSegment(Segment(Point(0, 0), Point(10, 0)), 4)
        val circle = Disc(Point(5, 10), 3)
        val pair = segment.nearest(circle)
        assertEquals(Point(5, 2), pair.first)
        assertEquals(Point(5, 7), pair.second)
    }

    @Test
    fun nearestPointsCompoundShapes() {
        val compoundA = CompoundShape(listOf(Disc(Point(0, 0), 5), rectangle(Point(10, 0), Point(5, 5))))
        val compoundB = CompoundShape(listOf(Disc(Point(20, 0), 3)))
        val pair = compoundA.nearest(compoundB)
        assertEquals(Point(10, 0), pair.first)
        assertEquals(Point(17, 0), pair.second)
    }

    @Test
    fun nearestPointsPolySetToCircle() {
        val polySet = polygonsOf(squareAt(0, 0, 10))
        val circle = Disc(Point(15, 5), 3)
        val pair = polySet.nearest(circle)
        assertEquals(Point(12, 5), pair.second)
    }

    @Test
    fun nearestPointsRectToSegment() {
        val rect = rectangle(Point(0, 0), Point(10, 10))
        val segment = ThickSegment(Point(15, 5), Point(25, 5))
        val pair = rect.nearest(segment)
        assertEquals(Point(10, 5), pair.first)
        assertEquals(Point(15, 5), pair.second)
    }

    @Test
    fun nearestPointsRectToLineChain() {
        val rect = rectangle(Point(0, 0), Point(5, 5))
        val chain = polylineOf(10 to 0, 15 to 5, 10 to 10)
        val pair = rect.nearest(chain)
        assertEquals(Point(5, 0), pair.first)
        assertEquals(Point(10, 0), pair.second)
    }

    @Test
    fun nearestPointsSegmentToLineChain() {
        val segment = ThickSegment(Segment(Point(0, 0), Point(100, 0)), 20)
        val chain = polylineOf(50 to 100, 150 to 100, 150 to 50)
        val pair = segment.nearest(chain)
        assertEquals(Point(107, 7), pair.first)
        assertEquals(Point(150, 50), pair.second)
    }

    @Test
    fun nearestPointsCircleToLineChain() {
        val circle = Disc(Point(0, 0), 3)
        val chain = polylineOf(10 to -5, 10 to 0, 10 to 5)
        val pair = circle.nearest(chain)
        assertEquals(Point(3, 0), pair.first)
        assertEquals(Point(10, 0), pair.second)
    }

    @Test
    fun nearestPointsArcToRect() {
        val arc = Arc(Point(0, 0), Point(5, 5), Point(10, 0))
        val rect = rectangle(Point(150, 2), Point(50, 6))
        val pair = arc.nearest(rect)
        assertEquals(Point(10, 0), pair.first)
        assertEquals(Point(50, 2), pair.second)
    }

    @Test
    fun nearestPointsArcToRectInsideStroke() {
        val arc = Arc(Point(-250, 0), Point(0, 250), Point(250, 0), 200)
        val rect = rectangle(Point(-10, 190), Point(10, 210))
        val pair = arc.nearest(rect)
        assertEquals(0L, pair.squaredDistance)
        assertEquals(pair.second, pair.first)
    }

    @Test
    fun nearestPointsArcToSegment() {
        val arc = Arc(Point(0, 0), Point(0, 10), Point(0, 20))
        val segment = ThickSegment(Point(15, 10), Point(25, 10))
        val pair = arc.nearest(segment)
        assertTrue(pair.first.x >= 0)
        assertEquals(Point(15, 10), pair.second)
    }

    @Test
    fun nearestPointsArcToSegmentOutsideStroke() {
        val arc = Arc(Point(-1000000, 0), Point(0, 1000000), Point(1000000, 0), 400000)
        val segment = ThickSegment(Point(-1000000, 1800000), Point(1000000, 1800000))
        val pair = arc.nearest(segment)
        assertEquals(Point(0, 1200000), pair.first)
        assertEquals(Point(0, 1800000), pair.second)
        assertEquals(600000L * 600000, pair.squaredDistance)
    }

    @Test
    fun nearestPointsArcToLineChain() {
        val arc = Arc(Point(0, 0), Point(5, 5), Point(10, 0))
        val chain = polylineOf(5 to 15, 5 to 10, 15 to 10)
        val pair = chain.nearest(arc)
        assertEquals(Point(5, 5), pair.second)
        assertEquals(Point(5, 10), pair.first)
    }

    @Test
    fun nearestPointsDistanceValidation() {
        val circleA = Disc(Point(0, 0), 5)
        val circleB = Disc(Point(20, 0), 3)
        val pair = circleA.nearest(circleB)
        val expectedDistance = 20 - 5 - 3
        val actualDistance = (pair.second - pair.first).length
        assertEquals(expectedDistance, actualDistance)
    }

    @Test
    fun nearestPointsSymmetryTest() {
        val rectA = rectangle(Point(0, 0), Point(5, 5))
        val circleB = Disc(Point(10, 2), 2)
        val pair1 = rectA.nearest(circleB)
        val pair2 = circleB.nearest(rectA)
        val dist1 = (pair1.second - pair1.first).length
        val dist2 = (pair2.second - pair2.first).length
        assertEquals(dist2, dist1, "Distance A->B: " + dist1 + " Distance B->A: " + dist2)
        assertEquals(pair2.second, pair1.first)
        assertEquals(pair2.first, pair1.second)
    }

    @Test
    fun nearestPointsMinimumDistanceValidation() {
        val segment = ThickSegment(Segment(Point(0, 0), Point(10, 0)), 0)
        val circle = Disc(Point(5, 5), 2)
        val pair = segment.nearest(circle)
        val minDist = (pair.second - pair.first).length
        for (x in 0..10 step 2) {
            val testPt = Point(x, 0)
            val circleClosest = circle.center + (testPt - circle.center).resized(circle.radius)
            val testDist = (circleClosest - testPt).length
            assertTrue(minDist <= testDist, "Found shorter distance at x=" + x + ": " + testDist + " vs " + minDist)
        }
    }

    @Test
    fun nearestPointsLineChainWithMixedArcs() {
        val chainA = polylineOf(0 to 0, 10 to 0)
        chainA.add(Arc(Point(10, 0), Point(15, 5), Point(20, 0)))
        chainA.add(Point(30, 0))
        val circle = Disc(Point(15, 15), 3)
        val pair = chainA.nearest(circle)
        assertEquals(Point(15, 12), pair.second)
    }

    @Test
    fun nearestPointsDegenerateShapesZeroWidthRect() {
        val rectA = rectangle(Point(0, 0), Point(0, 10))
        val circle = Disc(Point(5, 5), 2)
        val pair = rectA.nearest(circle)
        assertEquals(Point(0, 5), pair.first)
        assertEquals(Point(3, 5), pair.second)
    }

    @Test
    fun nearestPointsDegenerateShapesZeroLengthSegment() {
        val zeroSeg = ThickSegment(Point(5, 5), Point(5, 5))
        val circle = Disc(Point(10, 5), 3)
        val pair = circle.nearest(zeroSeg)
        assertEquals(Point(7, 5), pair.first)
        assertEquals(Point(5, 5), pair.second)
    }

    @Test
    fun nearestPointsSinglePointLineChain() {
        val singlePoint = polylineOf(0 to 0)
        val circle = Disc(Point(5, 0), 2)
        assertNull(singlePoint.nearestPoints(circle))
    }

    @Test
    fun nearestPointsNegativeCoordinates() {
        val circleA = Disc(Point(-10, -5), 3)
        val rect = rectangle(Point(0, -2), Point(5, 4))
        val pair = circleA.nearest(rect)
        assertEquals(Point(-7, -4), pair.first)
        assertEquals(Point(0, -2), pair.second)
    }

    @Test
    fun nearestPointsIdenticalShapes() {
        val circleA = Disc(Point(5, 5), 3)
        val circleB = Disc(Point(5, 5), 3)
        val pair = circleA.nearest(circleB)
        assertEquals(Point(8, 5), pair.first)
        assertEquals(Point(8, 5), pair.second)
    }

    @Test
    fun nearestPointsZeroSizeShapes() {
        val circleA = Disc(Point(0, 0), 0)
        val circleB = Disc(Point(10, 0), 5)
        val pair = circleA.nearest(circleB)
        assertEquals(Point(0, 0), pair.first)
        assertEquals(Point(5, 0), pair.second)
    }

    @Test
    fun nearestPointsVeryCloseShapes() {
        val circleA = Disc(Point(0, 0), 5)
        val circleB = Disc(Point(10, 0), 5)
        val pair = circleA.nearest(circleB)
        assertEquals(Point(5, 0), pair.first)
        assertEquals(Point(5, 0), pair.second)
    }
}
