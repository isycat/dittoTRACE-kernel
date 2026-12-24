package dittotrace.geometry

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SegmentTest {
    @Test
    fun segSegDistance() {
        for (c in segSegDistCases) {
            assertTrue(segDistanceCorrect(c.segA, c.segB, c.expDist))
        }
    }

    @Test
    fun segVecDistance() {
        for (c in segVecDistCases) {
            assertTrue(segVecDistanceCorrect(c.seg, c.vec, c.expDist))
        }
    }

    @Test
    fun segSegCollision() {
        for (c in segSegCollCases) {
            assertTrue(segCollideCorrect(c.segA, c.segB, c.clearance, c.expColl))
        }
    }

    @Test
    fun segSegCollinear() {
        for (c in segVecCollinearCases) {
            assertTrue(segCollinearCorrect(c.segA, c.segB, c.expResult))
        }
    }

    @Test
    fun segSegParallel() {
        for (c in segVecParallelCases) {
            assertTrue(segParallelCorrect(c.segA, c.segB, c.expResult))
        }
    }

    @Test
    fun segSegPerpendicular() {
        for (c in segVecPerpendicularCases) {
            assertTrue(segPerpendicularCorrect(c.segA, c.segB, c.expResult))
        }
    }

    @Test
    fun segCreateParallel() {
        for (c in segmentAndPointCases) {
            val perpendicular = c.seg.parallelThrough(c.vec)
            assertTrue(segParallelCorrect(perpendicular, c.seg, true))
            assertTrue(segVecDistanceCorrect(perpendicular, c.vec, 0))
        }
    }

    @Test
    fun segCreatePerpendicular() {
        for (c in segmentAndPointCases) {
            val perpendicular = c.seg.perpendicularThrough(c.vec)
            assertTrue(segPerpendicularCorrect(perpendicular, c.seg, true))
            assertTrue(segVecDistanceCorrect(perpendicular, c.vec, 0))
        }
    }

    @Test
    fun lineDistance() {
        val seg = Segment(Point(0, 0), Point(10, 0))
        assertEquals(0, seg.lineDistance(Point(5, 0)))
        assertEquals(8, seg.lineDistance(Point(5, 8)))
    }

    @Test
    fun squaredDistanceLongSegmentNoCancellation() {
        val seg = Segment(Point(0, 0), Point(700000000, 700000001))
        val pt = Point(350001004, 350000992)
        assertTrue(abs(seg.squaredDistanceTo(pt) - 78) <= 1)
        assertEquals(8, seg.distanceTo(pt))
        assertFalse(seg.collides(Segment(pt, pt), 0))
    }

    @Test
    fun squaredDistanceLongSegmentRandom() {
        val rng = Random(12345)
        fun coord(rng: Random) = rng.nextInt(-500000000, 500000000 + 1)
        fun offs(rng: Random) = rng.nextInt(-40, 40 + 1)
        fun frac(rng: Random) = rng.nextDouble(0.05, 0.95)
        for (i in 0 until 2000) {
            val a = Point(coord(rng), coord(rng))
            val b = Point(coord(rng), coord(rng))
            val t = frac(rng)
            val p = Point((a.x + t * (b.x.toDouble() - a.x)).toInt() + offs(rng), (a.y + t * (b.y.toDouble() - a.y)).toInt() + offs(rng))
            val abx = (b.x.toDouble() - a.x)
            val aby = (b.y.toDouble() - a.y)
            val apx = (p.x.toDouble() - a.x)
            val apy = (p.y.toDouble() - a.y)
            val e = apx * abx + apy * aby
            val f = abx * abx + aby * aby
            if (e <= 0 || e >= f) {
                continue
            }
            val cr = abx * apy - aby * apx
            val expected = cr * cr / f
            assertTrue(abs(Segment(a, b).squaredDistanceTo(p).toDouble() - expected) <= 1.0)
        }
    }

    @Test
    fun lineDistanceSided() {
        val seg = Segment(Point(0, 0), Point(10, 0))
        assertEquals(8, seg.signedLineDistance(Point(5, 8)))
        assertEquals(-8, seg.signedLineDistance(Point(5, -8)))
    }

    @Test
    fun segSegIntersection() {
        for (c in segIntersectCases) {
            assertTrue(segIntersectCorrect(c))
        }
    }

    @Test
    fun intersectLargeCoordinates() {
        val segA = Segment(Point(1000000000, 0), Point(-1000000000, 0))
        val segB = Segment(Point(0, 1000000000), Point(0, -1000000000))
        val intersection = segA.crossing(segB)
        assertNotNull(intersection)
        assertEquals(0, intersection.x)
        assertEquals(0, intersection.y)
    }

    @Test
    fun intersectOverflowDetection() {
        val crossing = Segment(
            Point(0, 0),
            Point(Int.MAX_VALUE, Int.MAX_VALUE),
        ).crossing(Segment(Point(Int.MAX_VALUE, 0), Point(0, Int.MAX_VALUE)))
        assertEquals(Point(1073741823, 1073741824), crossing)
    }

    @Test
    fun intersectPrecisionEdgeCases() {
        val segA = Segment(Point(0, 0), Point(1000000, 1))
        val segB = Segment(Point(500000, -1), Point(500000, 2))
        val intersection = segA.crossing(segB)
        assertNotNull(intersection)
        assertEquals(500000, intersection.x)
        assertTrue(intersection.y >= 0 && intersection.y <= 1)
    }

    @Test
    fun intersectIgnoreEndpointsEdgeCases() {
        val segA = Segment(Point(0, 0), Point(10, 0))
        val segB = Segment(Point(5, -5), Point(5, 5))
        val intersection1 = segA.crossing(segB)
        assertNotNull(intersection1)
        assertEquals(Point(5, 0), intersection1)
        val intersection2 = segA.crossing(segB, ignoreEnds = true)
        assertNotNull(intersection2)
        assertEquals(Point(5, 0), intersection2)
        val segC = Segment(Point(10, 0), Point(20, 0))
        val intersection3 = segA.crossing(segC)
        assertNotNull(intersection3)
        assertEquals(Point(10, 0), intersection3)
        val intersection4 = segA.crossing(segC, ignoreEnds = true)
        assertNull(intersection4)
    }

    @Test
    fun intersectCollinearRegressionTests() {
        val seg1 = Segment(Point(0, 5), Point(10, 5))
        val seg2 = Segment(Point(5, 5), Point(15, 5))
        val intersection = seg1.crossing(seg2)
        assertNotNull(intersection)
        assertEquals(5, intersection.y)
        assertTrue(intersection.x >= 5 && intersection.x <= 10)
        val seg3 = Segment(Point(3, 0), Point(3, 20))
        val seg4 = Segment(Point(3, 5), Point(3, 15))
        val intersection2 = seg3.crossing(seg4)
        assertNotNull(intersection2)
        assertEquals(3, intersection2.x)
        assertTrue(intersection2.y >= 5 && intersection2.y <= 15)
        val seg5 = Segment(Point(0, 0), Point(10, 10))
        val seg6 = Segment(Point(5, 5), Point(15, 15))
        val intersection3 = seg5.crossing(seg6)
        assertNotNull(intersection3)
        assertTrue(intersection3.x >= 5 && intersection3.x <= 10)
        assertTrue(intersection3.y >= 5 && intersection3.y <= 10)
        assertEquals(intersection3.y, intersection3.x)
        val seg7 = Segment(Point(0, 0), Point(5, 0))
        val seg8 = Segment(Point(5, 0), Point(10, 0))
        val intersection4 = seg7.crossing(seg8)
        assertNotNull(intersection4)
        assertEquals(Point(5, 0), intersection4)
        val intersection5 = seg7.crossing(seg8, ignoreEnds = true)
        assertNull(intersection5)
        val seg9 = Segment(Point(0, 0), Point(5, 0))
        val seg10 = Segment(Point(10, 0), Point(15, 0))
        val intersection6 = seg9.crossing(seg10)
        assertNull(intersection6)
    }

    @Test
    fun intersectBoundingBoxOptimization() {
        val seg1 = Segment(Point(0, 0), Point(10, 10))
        val seg2 = Segment(Point(100, 100), Point(110, 110))
        val intersection = seg1.crossing(seg2)
        assertNull(intersection)
        val seg3 = Segment(Point(0, 0), Point(10, 0))
        val seg4 = Segment(Point(5, 5), Point(15, 5))
        val intersection2 = seg3.crossing(seg4)
        assertNull(intersection2)
        val seg5 = Segment(Point(0, 0), Point(10, 10))
        val seg6 = Segment(Point(10, 0), Point(0, 10))
        val intersection3 = seg5.crossing(seg6)
        assertNotNull(intersection3)
        assertEquals(Point(5, 5), intersection3)
    }

    @Test
    fun intersectLineVsSegmentMode() {
        val seg1 = Segment(Point(0, 0), Point(5, 0))
        val seg2 = Segment(Point(10, -5), Point(10, 5))
        val segmentIntersect = seg1.crossing(seg2)
        assertNull(segmentIntersect)
        val lineIntersect = seg1.lineCrossing(seg2)
        assertNotNull(lineIntersect)
        assertEquals(Point(10, 0), lineIntersect)
        val seg3 = Segment(Point(0, 0), Point(10, 0))
        val seg4 = Segment(Point(20, 0), Point(30, 0))
        val segmentIntersect2 = seg3.crossing(seg4)
        assertNull(segmentIntersect2)
        val lineIntersect2 = seg3.lineCrossing(seg4)
        assertNotNull(lineIntersect2)
    }

    @Test
    fun intersectNumericalStability() {
        val seg1 = Segment(Point(0, 0), Point(1, 1))
        val seg2 = Segment(Point(0, 1), Point(1, 0))
        val intersection = seg1.crossing(seg2)
        assertNotNull(intersection)
        assertTrue(intersection.x >= 0 && intersection.x <= 1)
        assertTrue(intersection.y >= 0 && intersection.y <= 1)
        val seg3 = Segment(Point(0, 0), Point(1000, 1))
        val seg4 = Segment(Point(0, 1), Point(1000, 2))
        val intersection2 = seg3.crossing(seg4)
        assertNull(intersection2)
        val seg5 = Segment(Point(0, 0), Point(1000000, 1))
        val seg6 = Segment(Point(500000, -1), Point(500000, 2))
        val intersection3 = seg5.crossing(seg6)
        assertNotNull(intersection3)
        assertEquals(500000, intersection3.x)
    }

    @Test
    fun intersectZeroLengthSegments() {
        val point1 = Point(5, 5)
        val point2 = Point(10, 10)
        val pointSeg1 = Segment(point1, point1)
        val pointSeg2 = Segment(point2, point2)
        val normalSeg = Segment(Point(0, 5), Point(10, 5))
        val intersection1 = pointSeg1.crossing(normalSeg)
        assertNotNull(intersection1)
        assertEquals(point1, intersection1)
        val intersection2 = pointSeg2.crossing(normalSeg)
        assertNull(intersection2)
        val pointSeg3 = Segment(point1, point1)
        val intersection3 = pointSeg1.crossing(pointSeg3)
        assertNotNull(intersection3)
        assertEquals(point1, intersection3)
        val intersection4 = pointSeg1.crossing(pointSeg2)
        assertNull(intersection4)
        val lineSeg = Segment(Point(0, 0), Point(1, 1))
        val pointOnLine = Segment(Point(100, 100), Point(100, 100))
        val intersection5 = pointOnLine.crossing(lineSeg)
        assertNull(intersection5)
        val intersection6 = pointOnLine.lineCrossing(lineSeg)
        assertNotNull(intersection6)
        assertEquals(Point(100, 100), intersection6)
    }

    @Test
    fun segLineIntersection() {
        for (c in segLineIntersectCases) {
            assertTrue(segLineIntersectCorrect(c.seg, c.slope, c.offset, c.expIntersect, c.expPoint))
        }
    }

    @Test
    fun intersectLineVerticalSegments() {
        val verticalSeg = Segment(Point(5, 0), Point(5, 10))
        assertEquals(Point(5, 7), verticalSeg.crossingWithLine(0.0, 7.0))
        assertEquals(Point(5, 5), verticalSeg.crossingWithLine(2.0, -5.0))
        assertNull(verticalSeg.crossingWithLine(1.0, 20.0))
    }

    @Test
    fun intersectLineVerticalSegmentsCorrection() {
        val verticalSeg = Segment(Point(5, 0), Point(5, 10))
        assertNull(verticalSeg.crossingWithLine(1.0, 20.0))
        assertEquals(Point(5, 5), verticalSeg.crossingWithLine(0.5, 2.0))
    }

    @Test
    fun intersectLineVerticalSegmentMissBeyondIntRange() {
        val verticalSeg = Segment(Point(95808800, -71602600), Point(95808800, -66903600))
        assertNull(verticalSeg.crossingWithLine(-1.0, -2219500000.0))
        assertNull(verticalSeg.crossingWithLine(1.0, 2219500000.0))
        assertEquals(Point(95808800, -69808800), verticalSeg.crossingWithLine(-1.0, 26000000.0))
    }

    @Test
    fun intersectLineParallelDetection() {
        val horizontalSeg = Segment(Point(0, 5), Point(10, 5))
        assertNull(horizontalSeg.crossingWithLine(0.0, 8.0))
        assertEquals(Point(5, 5), horizontalSeg.crossingWithLine(0.0, 5.0))
        val diagonalSeg = Segment(Point(0, 0), Point(10, 10))
        assertNull(diagonalSeg.crossingWithLine(1.0, 3.0))
        assertEquals(Point(5, 5), diagonalSeg.crossingWithLine(1.0, 0.0))
    }

    @Test
    fun intersectLinePrecisionEdgeCases() {
        val shallowSeg = Segment(Point(0, 100), Point(1000000, 101))
        val intersection = shallowSeg.crossingWithLine(1000.0, -499900.0)
        if (intersection != null) {
            assertTrue(intersection.x >= 0 && intersection.x <= 1000000)
            assertTrue(intersection.y >= 100 && intersection.y <= 101)
        }
        val largeSeg = Segment(Point(1000000, 1000000), Point(2000000, 2000000))
        assertEquals(Point(1500000, 1500000), largeSeg.crossingWithLine(1.0, 0.0))
    }

    @Test
    fun intersectLineZeroLengthSegments() {
        val point = Point(10, 20)
        val pointSeg = Segment(point, point)
        assertEquals(point, pointSeg.crossingWithLine(2.0, 0.0))
        assertNull(pointSeg.crossingWithLine(3.0, 0.0))
        assertEquals(point, pointSeg.crossingWithLine(0.0, 20.0))
    }
}

private fun segCollideCorrect(segA: Segment, segB: Segment, clearance: Int, exp: Boolean): Boolean {
    val atoB = segA.collides(segB, clearance)
    val btoA = segB.collides(segA, clearance)
    val ok = (atoB == exp) && (btoA == exp)
    if (atoB != btoA) {
    } else if (!ok) {
    }
    return ok
}

private fun segDistanceCorrect(segA: Segment, segB: Segment, exp: Int): Boolean {
    val atoB = segA.distanceTo(segB)
    val btoA = segB.distanceTo(segA)
    var ok = (atoB == exp) && (btoA == exp)
    if (atoB != btoA) {
    } else if (!ok) {
    }
    ok = ok && segCollideCorrect(segA, segB, 0, exp == 0)
    return ok
}

private fun segVecDistanceCorrect(seg: Segment, vec: Point, exp: Int): Boolean {
    val squaredDistance = seg.squaredDistanceTo(vec)
    assertTrue(squaredDistance >= 0)
    val dist = seg.distanceTo(vec)
    val ok = (dist == exp)
    if (!ok) {
    }
    return ok
}

private fun segCollinearCorrect(segA: Segment, segB: Segment, exp: Boolean): Boolean {
    val atoB = segA.isInLineWith(segB)
    val btoA = segB.isInLineWith(segA)
    val ok = (atoB == exp) && (btoA == exp)
    if (atoB != btoA) {
    } else if (!ok) {
    }
    return ok
}

private fun segParallelCorrect(segA: Segment, segB: Segment, exp: Boolean): Boolean {
    val atoB = segA.isNearlyParallelTo(segB)
    val btoA = segB.isNearlyParallelTo(segA)
    val ok = (atoB == exp) && (btoA == exp)
    if (atoB != btoA) {
    } else if (!ok) {
    }
    return ok
}

private fun segPerpendicularCorrect(segA: Segment, segB: Segment, exp: Boolean): Boolean {
    val atoB = segA.isNearlyPerpendicularTo(segB)
    val btoA = segB.isNearlyPerpendicularTo(segA)
    val ok = (atoB == exp) && (btoA == exp)
    if (atoB != btoA) {
    } else if (!ok) {
    }
    return ok
}

private class SegSegDistanceCase(val caseName: String, val segA: Segment, val segB: Segment, val expDist: Int)

private val segSegDistCases = listOf(
    SegSegDistanceCase("Parallel, 10 apart", Segment(Point(0, 0), Point(10, 0)), Segment(Point(0, 10), Point(10, 10)), 10),
    SegSegDistanceCase("Non-parallel, 10 apart", Segment(Point(0, -5), Point(10, 0)), Segment(Point(0, 10), Point(10, 10)), 10),
    SegSegDistanceCase("Co-incident", Segment(Point(0, 0), Point(30, 0)), Segment(Point(10, 0), Point(20, 0)), 0),
    SegSegDistanceCase("Crossing", Segment(Point(0, -10), Point(0, 10)), Segment(Point(-20, 0), Point(20, 0)), 0),
    SegSegDistanceCase("T-junction", Segment(Point(0, -10), Point(0, 10)), Segment(Point(-20, 0), Point(0, 0)), 0),
    SegSegDistanceCase("T-junction (no touch)", Segment(Point(0, -10), Point(0, 10)), Segment(Point(-20, 0), Point(-2, 0)), 2),
    SegSegDistanceCase("Zero-length segment A", Segment(Point(0, 0), Point(0, 0)), Segment(Point(10, 0), Point(20, 0)), 10),
    SegSegDistanceCase("Zero-length segment B", Segment(Point(10, 0), Point(20, 0)), Segment(Point(0, 0), Point(0, 0)), 10),
    SegSegDistanceCase("Both zero-length", Segment(Point(0, 0), Point(0, 0)), Segment(Point(10, 0), Point(10, 0)), 10),
)

private class SegVectorDistanceCase(val caseName: String, val seg: Segment, val vec: Point, val expDist: Int)

private val segVecDistCases = listOf(
    SegVectorDistanceCase("On endpoint", Segment(Point(0, 0), Point(10, 0)), Point(0, 0), 0),
    SegVectorDistanceCase("On segment", Segment(Point(0, 0), Point(10, 0)), Point(3, 0), 0),
    SegVectorDistanceCase("At side", Segment(Point(0, 0), Point(10, 0)), Point(3, 2), 2),
    SegVectorDistanceCase("At end (collinear)", Segment(Point(0, 0), Point(10, 0)), Point(12, 0), 2),
    SegVectorDistanceCase("At end (not collinear)", Segment(Point(0, 0), Point(1000, 0)), Point(1000 + 200, 200), 282),
    SegVectorDistanceCase(
        "Issue 18473 (inside hit with rounding error)",
        Segment(Point(187360000, 42510000), Point(105796472, 42510000)),
        Point(106645000, 42510000),
        0,
    ),
    SegVectorDistanceCase(
        "Straight line x distance",
        Segment(Point(187360000, 42510000), Point(105796472, 42510000)),
        Point(197360000, 42510000),
        10000000,
    ),
    SegVectorDistanceCase(
        "Straight line -x distance",
        Segment(Point(187360000, 42510000), Point(105796472, 42510000)),
        Point(104796472, 42510000),
        1000000,
    ),
)

private class SegSegCollideCase(val caseName: String, val segA: Segment, val segB: Segment, val clearance: Int, val expColl: Boolean)

private val segSegCollCases = listOf(
    SegSegCollideCase("Parallel, 10 apart, 5 clear", Segment(Point(0, 0), Point(10, 0)), Segment(Point(0, 10), Point(10, 10)), 5, false),
    SegSegCollideCase(
        "Parallel, 10 apart, 10 clear",
        Segment(Point(0, 0), Point(10, 0)),
        Segment(Point(0, 10), Point(10, 10)),
        10,
        false,
    ),
    SegSegCollideCase("Parallel, 10 apart, 11 clear", Segment(Point(0, 0), Point(10, 0)), Segment(Point(0, 10), Point(10, 10)), 11, true),
    SegSegCollideCase(
        "T-junction, 2 apart, 2 clear",
        Segment(Point(0, -10), Point(0, 0)),
        Segment(Point(-20, 0), Point(-2, 0)),
        2,
        false,
    ),
    SegSegCollideCase("T-junction, 2 apart, 3 clear", Segment(Point(0, -10), Point(0, 0)), Segment(Point(-20, 0), Point(-2, 0)), 3, true),
    SegSegCollideCase(
        "Zero-length segment A, 10 apart",
        Segment(Point(0, 0), Point(0, 0)),
        Segment(Point(10, 0), Point(20, 0)),
        0,
        false,
    ),
    SegSegCollideCase(
        "Zero-length segment A, 10 apart, 9 clear",
        Segment(Point(0, 0), Point(0, 0)),
        Segment(Point(10, 0), Point(20, 0)),
        9,
        false,
    ),
    SegSegCollideCase(
        "Zero-length segment A, 10 apart, 10 clear",
        Segment(Point(0, 0), Point(0, 0)),
        Segment(Point(10, 0), Point(20, 0)),
        10,
        false,
    ),
    SegSegCollideCase(
        "Zero-length segment A, 10 apart, 11 clear",
        Segment(Point(0, 0), Point(0, 0)),
        Segment(Point(10, 0), Point(20, 0)),
        11,
        true,
    ),
    SegSegCollideCase(
        "Zero-length segment B, 10 apart",
        Segment(Point(10, 0), Point(20, 0)),
        Segment(Point(0, 0), Point(0, 0)),
        0,
        false,
    ),
    SegSegCollideCase("Both zero-length, same point", Segment(Point(5, 5), Point(5, 5)), Segment(Point(5, 5), Point(5, 5)), 0, true),
    SegSegCollideCase("Both zero-length, 10 apart", Segment(Point(0, 0), Point(0, 0)), Segment(Point(10, 0), Point(10, 0)), 0, false),
    SegSegCollideCase("Zero-length on segment", Segment(Point(5, 0), Point(5, 0)), Segment(Point(0, 0), Point(10, 0)), 0, true),
    SegSegCollideCase(
        "Zero-length near segment, x overlaps but y differs",
        Segment(Point(5, 5), Point(5, 5)),
        Segment(Point(0, 0), Point(10, 0)),
        0,
        false,
    ),
    SegSegCollideCase(
        "Zero-length near segment, x overlaps but y differs, 4 clear",
        Segment(Point(5, 5), Point(5, 5)),
        Segment(Point(0, 0), Point(10, 0)),
        4,
        false,
    ),
    SegSegCollideCase(
        "Zero-length near segment, x overlaps but y differs, 5 clear",
        Segment(Point(5, 5), Point(5, 5)),
        Segment(Point(0, 0), Point(10, 0)),
        5,
        false,
    ),
    SegSegCollideCase(
        "Zero-length near segment, x overlaps but y differs, 6 clear",
        Segment(Point(5, 5), Point(5, 5)),
        Segment(Point(0, 0), Point(10, 0)),
        6,
        true,
    ),
)

private class SegSegBooleanCase(val caseName: String, val segA: Segment, val segB: Segment, val expResult: Boolean)

private val segVecCollinearCases = listOf(
    SegSegBooleanCase("coincident", Segment(Point(0, 0), Point(10, 0)), Segment(Point(0, 0), Point(10, 0)), true),
    SegSegBooleanCase("end-to-end", Segment(Point(0, 0), Point(10, 0)), Segment(Point(10, 0), Point(20, 0)), true),
    SegSegBooleanCase("In segment", Segment(Point(0, 0), Point(10, 0)), Segment(Point(4, 0), Point(7, 0)), true),
    SegSegBooleanCase("At side, parallel", Segment(Point(0, 0), Point(10, 0)), Segment(Point(4, 1), Point(7, 1)), false),
    SegSegBooleanCase("crossing", Segment(Point(0, 0), Point(10, 0)), Segment(Point(5, -5), Point(5, 5)), false),
)

private val segVecParallelCases = listOf(
    SegSegBooleanCase("coincident", Segment(Point(0, 0), Point(10, 0)), Segment(Point(0, 0), Point(10, 0)), true),
    SegSegBooleanCase("end-to-end", Segment(Point(0, 0), Point(10, 0)), Segment(Point(10, 0), Point(20, 0)), true),
    SegSegBooleanCase("In segment", Segment(Point(0, 0), Point(10, 0)), Segment(Point(4, 0), Point(7, 0)), true),
    SegSegBooleanCase("At side, parallel", Segment(Point(0, 0), Point(10, 0)), Segment(Point(4, 1), Point(7, 1)), true),
    SegSegBooleanCase("crossing", Segment(Point(0, 0), Point(10, 0)), Segment(Point(5, -5), Point(5, 5)), false),
)

private val segVecPerpendicularCases = listOf(
    SegSegBooleanCase("coincident", Segment(Point(0, 0), Point(10, 0)), Segment(Point(0, 0), Point(10, 0)), false),
    SegSegBooleanCase("end-to-end", Segment(Point(0, 0), Point(10, 0)), Segment(Point(10, 0), Point(20, 0)), false),
    SegSegBooleanCase("In segment", Segment(Point(0, 0), Point(10, 0)), Segment(Point(4, 0), Point(7, 0)), false),
    SegSegBooleanCase("At side, parallel", Segment(Point(0, 0), Point(10, 0)), Segment(Point(4, 1), Point(7, 1)), false),
    SegSegBooleanCase("crossing 45 deg", Segment(Point(0, 0), Point(10, 0)), Segment(Point(0, 0), Point(5, 5)), false),
    SegSegBooleanCase("very nearly perpendicular", Segment(Point(0, 0), Point(10, 0)), Segment(Point(0, 0), Point(1, 10)), true),
    SegSegBooleanCase("not really perpendicular", Segment(Point(0, 0), Point(10, 0)), Segment(Point(0, 0), Point(3, 10)), false),
    SegSegBooleanCase("perpendicular", Segment(Point(0, 0), Point(10, 0)), Segment(Point(0, 0), Point(0, 10)), true),
    SegSegBooleanCase("perpendicular not intersecting", Segment(Point(0, 0), Point(10, 0)), Segment(Point(15, 5), Point(15, 10)), true),
)

private class SegVecCase(val caseName: String, val seg: Segment, val vec: Point)

private val segmentAndPointCases = listOf(
    SegVecCase("Horizontal: point on edge of seg", Segment(Point(0, 0), Point(10, 0)), Point(0, 0)),
    SegVecCase("Horizontal: point in middle of seg", Segment(Point(0, 0), Point(10, 0)), Point(5, 0)),
    SegVecCase("Horizontal: point outside seg", Segment(Point(0, 0), Point(10, 0)), Point(20, 20)),
    SegVecCase("Vertical: point on edge of seg", Segment(Point(0, 0), Point(0, 10)), Point(0, 0)),
    SegVecCase("Vertical: point in middle of seg", Segment(Point(0, 0), Point(0, 10)), Point(0, 5)),
    SegVecCase("Vertical: point outside seg", Segment(Point(0, 0), Point(0, 10)), Point(20, 20)),
)

private class SegSegIntersectCase(
    val caseName: String,
    val segA: Segment,
    val segB: Segment,
    val ignoreEndpoints: Boolean,
    val lines: Boolean,
    val expIntersect: Boolean,
    val expPoint: Point,
)

private val segIntersectCases = listOf(
    SegSegIntersectCase(
        "Crossing at origin",
        Segment(Point(-10, 0), Point(10, 0)),
        Segment(Point(0, -10), Point(0, 10)),
        false,
        false,
        true,
        Point(0, 0),
    ),
    SegSegIntersectCase(
        "Crossing at (5,5)",
        Segment(Point(0, 5), Point(10, 5)),
        Segment(Point(5, 0), Point(5, 10)),
        false,
        false,
        true,
        Point(5, 5),
    ),
    SegSegIntersectCase(
        "T-junction intersection",
        Segment(Point(0, 0), Point(10, 0)),
        Segment(Point(5, -5), Point(5, 0)),
        false,
        false,
        true,
        Point(5, 0),
    ),
    SegSegIntersectCase(
        "Parallel segments",
        Segment(Point(0, 0), Point(10, 0)),
        Segment(Point(0, 5), Point(10, 5)),
        false,
        false,
        false,
        Point(0, 0),
    ),
    SegSegIntersectCase(
        "Separated segments",
        Segment(Point(0, 0), Point(5, 0)),
        Segment(Point(10, 0), Point(15, 0)),
        false,
        false,
        false,
        Point(0, 0),
    ),
    SegSegIntersectCase(
        "Lines would intersect, but segments don't",
        Segment(Point(0, 0), Point(2, 0)),
        Segment(Point(5, -5), Point(5, 5)),
        false,
        false,
        false,
        Point(0, 0),
    ),
    SegSegIntersectCase(
        "Endpoint touching - should intersect",
        Segment(Point(0, 0), Point(10, 0)),
        Segment(Point(10, 0), Point(20, 0)),
        false,
        false,
        true,
        Point(10, 0),
    ),
    SegSegIntersectCase(
        "Endpoint touching - ignore endpoints",
        Segment(Point(0, 0), Point(10, 0)),
        Segment(Point(10, 0), Point(20, 0)),
        true,
        false,
        false,
        Point(0, 0),
    ),
    SegSegIntersectCase(
        "Endpoint touching at angle",
        Segment(Point(0, 0), Point(10, 0)),
        Segment(Point(10, 0), Point(15, 5)),
        false,
        false,
        true,
        Point(10, 0),
    ),
    SegSegIntersectCase(
        "Collinear overlapping segments",
        Segment(Point(0, 0), Point(10, 0)),
        Segment(Point(5, 0), Point(15, 0)),
        false,
        false,
        true,
        Point(7, 0),
    ),
    SegSegIntersectCase(
        "Collinear non-overlapping segments",
        Segment(Point(0, 0), Point(5, 0)),
        Segment(Point(10, 0), Point(15, 0)),
        false,
        false,
        false,
        Point(0, 0),
    ),
    SegSegIntersectCase(
        "Collinear touching at endpoint",
        Segment(Point(0, 0), Point(10, 0)),
        Segment(Point(10, 0), Point(20, 0)),
        false,
        false,
        true,
        Point(10, 0),
    ),
    SegSegIntersectCase(
        "Collinear contained segment",
        Segment(Point(0, 0), Point(20, 0)),
        Segment(Point(5, 0), Point(15, 0)),
        false,
        false,
        true,
        Point(10, 0),
    ),
    SegSegIntersectCase(
        "Collinear vertical overlapping",
        Segment(Point(5, 0), Point(5, 10)),
        Segment(Point(5, 5), Point(5, 15)),
        false,
        false,
        true,
        Point(5, 7),
    ),
    SegSegIntersectCase(
        "Lines intersect, segments don't",
        Segment(Point(0, 0), Point(2, 0)),
        Segment(Point(5, -5), Point(5, 5)),
        false,
        true,
        true,
        Point(5, 0),
    ),
    SegSegIntersectCase(
        "Parallel lines (infinite)",
        Segment(Point(0, 0), Point(10, 0)),
        Segment(Point(0, 5), Point(10, 5)),
        false,
        true,
        false,
        Point(0, 0),
    ),
    SegSegIntersectCase(
        "Collinear lines (infinite)",
        Segment(Point(0, 0), Point(10, 0)),
        Segment(Point(20, 0), Point(30, 0)),
        false,
        true,
        true,
        Point(10, 0),
    ),
    SegSegIntersectCase(
        "Zero-length segment intersection",
        Segment(Point(5, 5), Point(5, 5)),
        Segment(Point(0, 5), Point(10, 5)),
        false,
        false,
        true,
        Point(5, 5),
    ),
    SegSegIntersectCase(
        "Both zero-length, same point",
        Segment(Point(5, 5), Point(5, 5)),
        Segment(Point(5, 5), Point(5, 5)),
        false,
        false,
        true,
        Point(5, 5),
    ),
    SegSegIntersectCase(
        "Both zero-length, different points",
        Segment(Point(5, 5), Point(5, 5)),
        Segment(Point(10, 10), Point(10, 10)),
        false,
        false,
        false,
        Point(0, 0),
    ),
    SegSegIntersectCase(
        "45-degree crossing",
        Segment(Point(0, 0), Point(10, 10)),
        Segment(Point(0, 10), Point(10, 0)),
        false,
        false,
        true,
        Point(5, 5),
    ),
    SegSegIntersectCase(
        "Arbitrary angle crossing",
        Segment(Point(0, 0), Point(6, 8)),
        Segment(Point(0, 8), Point(6, 0)),
        false,
        false,
        true,
        Point(3, 4),
    ),
    SegSegIntersectCase(
        "Far apart horizontal segments",
        Segment(Point(0, 0), Point(10, 0)),
        Segment(Point(100, 0), Point(110, 0)),
        false,
        false,
        false,
        Point(0, 0),
    ),
    SegSegIntersectCase(
        "Far apart vertical segments",
        Segment(Point(0, 0), Point(0, 10)),
        Segment(Point(0, 100), Point(0, 110)),
        false,
        false,
        false,
        Point(0, 0),
    ),
    SegSegIntersectCase(
        "Far apart diagonal segments",
        Segment(Point(0, 0), Point(10, 10)),
        Segment(Point(100, 100), Point(110, 110)),
        false,
        false,
        false,
        Point(0, 0),
    ),
)
private fun segIntersectCorrect(case: SegSegIntersectCase): Boolean {
    val crossings = listOf(
        case.segA.crossing(case.segB, case.ignoreEndpoints, case.lines),
        case.segB.crossing(case.segA, case.ignoreEndpoints, case.lines),
    )
    return crossings.all { crossing ->
        (crossing != null) == case.expIntersect && (crossing == null || case.expPoint == Point.ZERO || isNear(crossing, case.expPoint))
    }
}

private fun isNear(a: Point, b: Point): Boolean = abs(a.x - b.x) <= 1 && abs(a.y - b.y) <= 1

private class SegLineIntersectCase(
    val caseName: String,
    val seg: Segment,
    val slope: Double,
    val offset: Double,
    val expIntersect: Boolean,
    val expPoint: Point,
)

private fun segLineIntersectCorrect(
    seg: Segment,
    slope: Double,
    offset: Double,
    expIntersect: Boolean,
    expPoint: Point = Point.ZERO,
): Boolean {
    val intersection = seg.crossingWithLine(slope, offset)
    val intersects = intersection != null
    var ok = (intersects == expIntersect)
    if (!ok) {
    }
    if (intersection != null && ok && expPoint != Point.ZERO) {
        val tolerance = 1
        val pointOk = (abs(intersection.x - expPoint.x) <= tolerance && abs(intersection.y - expPoint.y) <= tolerance)
        if (!pointOk) {
            ok = false
        }
    }
    return ok
}

private val segLineIntersectCases = listOf(
    SegLineIntersectCase("Horizontal segment, diagonal line", Segment(Point(0, 5), Point(10, 5)), 1.0, 0.0, true, Point(5, 5)),
    SegLineIntersectCase("Vertical segment, horizontal line", Segment(Point(5, 0), Point(5, 10)), 0.0, 3.0, true, Point(5, 3)),
    SegLineIntersectCase("Diagonal segment, horizontal line crossing", Segment(Point(0, 0), Point(10, 10)), 0.0, 5.0, true, Point(5, 5)),
    SegLineIntersectCase(
        "Diagonal segment, vertical line (steep slope)",
        Segment(Point(0, 0), Point(10, 10)),
        1000.0,
        -5000.0,
        true,
        Point(5, 5),
    ),
    SegLineIntersectCase(
        "Horizontal segment, parallel horizontal line",
        Segment(Point(0, 5), Point(10, 5)),
        0.0,
        10.0,
        false,
        Point(0, 0),
    ),
    SegLineIntersectCase("Diagonal segment, parallel line", Segment(Point(0, 0), Point(10, 10)), 1.0, 5.0, false, Point(0, 0)),
    SegLineIntersectCase("Segment above line", Segment(Point(0, 10), Point(10, 10)), 0.0, 5.0, false, Point(0, 0)),
    SegLineIntersectCase("Segment to left of steep line", Segment(Point(0, 0), Point(2, 2)), 1.0, 10.0, false, Point(0, 0)),
    SegLineIntersectCase("Horizontal segment on horizontal line", Segment(Point(0, 5), Point(10, 5)), 0.0, 5.0, true, Point(5, 5)),
    SegLineIntersectCase("Diagonal segment on diagonal line", Segment(Point(0, 0), Point(10, 10)), 1.0, 0.0, true, Point(5, 5)),
    SegLineIntersectCase(
        "Vertical segment, any line slope (collinear impossible)",
        Segment(Point(5, 0), Point(5, 10)),
        2.0,
        -5.0,
        true,
        Point(5, 5),
    ),
    SegLineIntersectCase("Zero-length segment (point) on line", Segment(Point(3, 7), Point(3, 7)), 2.0, 1.0, true, Point(3, 7)),
    SegLineIntersectCase("Zero-length segment (point) not on line", Segment(Point(3, 5), Point(3, 5)), 2.0, 1.0, false, Point(0, 0)),
    SegLineIntersectCase("Line with zero slope (horizontal)", Segment(Point(0, 0), Point(10, 5)), 0.0, 2.5, true, Point(5, 2)),
    SegLineIntersectCase("Very steep positive slope", Segment(Point(0, 0), Point(10, 1)), 100.0, -250.0, true, Point(2, 0)),
    SegLineIntersectCase("Very steep negative slope", Segment(Point(0, 0), Point(10, 10)), -100.0, 505.0, true, Point(5, 5)),
    SegLineIntersectCase("Fractional slope", Segment(Point(0, 0), Point(12, 8)), 0.5, 1.0, true, Point(6, 4)),
    SegLineIntersectCase("Line passes through segment start point", Segment(Point(2, 3), Point(80, 90)), 1.0, 1.0, true, Point(2, 3)),
    SegLineIntersectCase("Line passes through segment end point", Segment(Point(20, 30), Point(8, 9)), 1.0, 1.0, true, Point(8, 9)),
    SegLineIntersectCase("Line intersects near endpoint", Segment(Point(0, 0), Point(10, 0)), 0.0, 0.0, true, Point(5, 0)),
    SegLineIntersectCase("Nearly parallel lines", Segment(Point(0, 0), Point(1000, 1)), 0.0011, -0.05, true, Point(500, 1)),
    SegLineIntersectCase("Line intersection outside segment bounds", Segment(Point(5, 5), Point(10, 10)), 1.0, -10.0, false, Point(0, 0)),
)
