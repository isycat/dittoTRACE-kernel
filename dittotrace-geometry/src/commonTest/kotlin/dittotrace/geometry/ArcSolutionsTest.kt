package dittotrace.geometry

import dittotrace.maths.atan2
import dittotrace.maths.cos
import dittotrace.maths.rounded
import dittotrace.maths.sin
import dittotrace.testkit.assertClose
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ArcSolutionsTest {
    @Test
    fun projectLandsOnBisector() {
        val start = Point(0, 0)
        val end = Point(1000000, 0)
        assertEquals(Point(500000, 300000), onBisector(start, end, Point(700000, 300000)))
        assertEquals(Point(500000, -900000), onBisector(start, end, Point(-40, -900000)))
        val p = onBisector(Point(0, 0), Point(1000000, 1000000), Point(900000, 100000))
        assertTrue(abs(dist(p, RealPoint(0.0, 0.0)) - dist(p, RealPoint(1000000.0, 1000000.0))) < 1.0)
        assertEquals(Point(12, 34), onBisector(start, start, Point(12, 34)))
    }

    @Test
    fun throughPointsQuarterCircle() {
        val start = Point(1000000, 0)
        val end = Point(0, 1000000)
        val sol = assertNotNull(arcThrough(start, Point(707107, 707107), end))
        checkConsistent(sol, start, end)
        assertTrue(abs(sol.center.x) < 1.5)
        assertTrue(abs(sol.center.y) < 1.5)
        assertTrue(abs(sol.radius - 1000000.0) < 1.5)
        assertTrue(dist(sol.arc.mid, RealPoint(707107.0, 707107.0)) <= 1.5)
        assertTrue(abs(sweepDegrees(sol) - 90.0) < 1e-2)
    }

    @Test
    fun throughPointsMajorArcMidIsHalfway() {
        val start = Point(1000000, 0)
        val end = Point(0, 1000000)
        val sol = assertNotNull(arcThrough(start, Point(-707107, -707107), end))
        checkConsistent(sol, start, end)
        assertTrue(abs(sweepDegrees(sol) - 270.0) < 1e-2)
        assertTrue(dist(sol.arc.mid, RealPoint(-707107.0, -707107.0)) <= 1.5)
    }

    @Test
    fun throughPointsDirectionFollowsOnArcPoint() {
        val a = Point(1000000, 0)
        val b = Point(0, 1000000)
        val on = Point(707107, 707107)
        val fwd = assertNotNull(arcThrough(a, on, b))
        val rev = assertNotNull(arcThrough(b, on, a))
        assertEquals(-orientation(rev), orientation(fwd))
        assertTrue(dist(fwd.center, rev.center) <= 1e-6)
        assertEquals(rev.arc.mid, fwd.arc.mid)
        assertEquals(b, rev.arc.start)
        assertEquals(a, rev.arc.end)
    }

    @Test
    fun throughPointsMirroredOnArcPointMirrorsMid() {
        val start = Point(0, 0)
        val end = Point(1000000, 0)
        val up = assertNotNull(arcThrough(start, Point(300000, 200000), end))
        val down = assertNotNull(arcThrough(start, Point(300000, -200000), end))
        checkConsistent(up, start, end)
        checkConsistent(down, start, end)
        assertTrue(up.arc.mid.y > 0)
        assertTrue(down.arc.mid.y < 0)
        assertEquals(down.arc.mid.x, up.arc.mid.x)
        assertEquals(-down.arc.mid.y, up.arc.mid.y)
    }

    @Test
    fun throughPointsDegenerateIsInvalid() {
        assertNull(arcThrough(Point(0, 0), Point(500, 0), Point(1000, 0)))
        assertNull(arcThrough(Point(0, 0), Point(500, 500), Point(1000, 1000)))
        assertNull(arcThrough(Point(0, 0), Point(0, 0), Point(1000, 1000)))
        assertNull(arcThrough(Point(5, 5), Point(700, 900), Point(5, 5)))
        assertNull(arcThrough(Point(5, 5), Point(5, 5), Point(5, 5)))
    }

    @Test
    fun throughPointsVeryShallowArc() {
        val start = Point(0, 0)
        val end = Point(2000000000, 0)
        val sol = assertNotNull(arcThrough(start, Point(1000000000, 1000), end))
        checkConsistent(sol, start, end)
        assertEquals(Point(1000000000, 1000), sol.arc.mid)
        assertClose(5.0e14, sol.radius, 1e-3)
    }

    @Test
    fun throughPointsOneNanometerSagitta() {
        val start = Point(-2000000000, 0)
        val end = Point(2000000000, 0)
        val sol = assertNotNull(arcThrough(start, Point(0, 1), end))
        assertEquals(Point(0, 1), sol.arc.mid)
        assertClose(2.0e18, sol.radius, 1e-6)
    }

    @Test
    fun throughPointsNearIntegerLimits() {
        val start = Point(-2000000000, 0)
        val end = Point(2000000000, 0)
        val sol = assertNotNull(arcThrough(start, Point(0, 1500000000), end))
        checkConsistent(sol, start, end, 4.0)
        assertEquals(Point(0, 1500000000), sol.arc.mid)
        assertClose((4.0e18 + 2.25e18) / 3.0e9, sol.radius, 1e-6)
    }

    @Test
    fun oppositeCornersNearBillionUnits() {
        val a = Point(-1000000000, -1000000000)
        val b = Point(1000000000, 1000000000)
        val through = assertNotNull(arcThrough(a, Point(1000000000, -1000000000), b))
        checkConsistent(through, a, b, 4.0)
        assertTrue(abs(sweepDegrees(through) - 180.0) < 1e-2)
        val mid = assertNotNull(arcWithMiddleAt(a, b, Point(300000000, -700000000)))
        checkConsistent(mid, a, b, 4.0)
        val center = assertNotNull(arcWithCenterAt(a, b, Point(0, 0), false))
        checkConsistent(center, a, b, 4.0)
        assertTrue(abs(sweepDegrees(center) - 180.0) < 1e-2)
        val tangent = assertNotNull(arcWithTangent(a, RealPoint(1.0, 0.0), b))
        checkConsistent(tangent, a, b, 4.0)
        assertTrue(tangent.center.x.isFinite() && tangent.center.y.isFinite())
        val p = onBisector(a, b, Point(1000000000, -1000000000))
        assertTrue(abs(dist(p, a.toReal()) - dist(p, b.toReal())) <= 1.0)
    }

    @Test
    fun midDragProjectsOntoBisector() {
        val start = Point(0, 0)
        val end = Point(1000000, 0)
        var sol = assertNotNull(arcWithMiddleAt(start, end, Point(700000, 300000)))
        checkConsistent(sol, start, end)
        assertEquals(Point(500000, 300000), sol.arc.mid)
        assertClose((500000.0 * 500000.0 + 300000.0 * 300000.0) / 600000.0, sol.radius, 1e-6)
        sol = assertNotNull(arcWithMiddleAt(start, end, Point(100, -250000)))
        checkConsistent(sol, start, end)
        assertEquals(Point(500000, -250000), sol.arc.mid)
    }

    @Test
    fun midDragDiagonalChordIsEquidistant() {
        val start = Point(123457, -98765)
        val end = Point(1000003, 777777)
        val sol = assertNotNull(arcWithMiddleAt(start, end, Point(100000, 900000)))
        checkConsistent(sol, start, end)
    }

    @Test
    fun midDragOnChordIsInvalid() {
        assertNull(arcWithMiddleAt(Point(0, 0), Point(1000000, 0), Point(300000, 0)))
        assertNull(arcWithMiddleAt(Point(0, 0), Point(1000000, 1000000), Point(900000, 900000)))
        assertNull(arcWithMiddleAt(Point(7, 7), Point(7, 7), Point(900000, 900000)))
    }

    @Test
    fun centerDragMinorIsDefault() {
        val start = Point(0, 0)
        val end = Point(1000000, 0)
        val sol = assertNotNull(arcWithCenterAt(start, end, Point(500000, 500000), false))
        checkConsistent(sol, start, end)
        assertTrue(dist(sol.center, RealPoint(500000.0, 500000.0)) <= 1e-6)
        assertTrue(abs(sweepDegrees(sol) - 90.0) < 1e-2)
        assertTrue(dist(sol.arc.mid, RealPoint(500000.0, (500000 - 707107).toDouble())) <= 1.5)
    }

    @Test
    fun centerDragMajorSweepsPastHalfTurn() {
        val start = Point(0, 0)
        val end = Point(1000000, 0)
        val sol = assertNotNull(arcWithCenterAt(start, end, Point(500000, 500000), true))
        checkConsistent(sol, start, end)
        assertTrue(abs(sweepDegrees(sol) - 270.0) < 1e-2)
        assertTrue(dist(sol.arc.mid, RealPoint(500000.0, (500000 + 707107).toDouble())) <= 1.5)
        val below = assertNotNull(arcWithCenterAt(start, end, Point(500000, -500000), false))
        checkConsistent(below, start, end)
        assertTrue(abs(sweepDegrees(below) - 90.0) < 1e-2)
        assertTrue(below.arc.mid.y > 0)
    }

    @Test
    fun centerDragOnChordIsSemicircle() {
        val start = Point(0, 0)
        val end = Point(1000000, 0)
        val minor = assertNotNull(arcWithCenterAt(start, end, Point(500000, 0), false))
        val major = assertNotNull(arcWithCenterAt(start, end, Point(500000, 0), true))
        checkConsistent(minor, start, end)
        checkConsistent(major, start, end)
        assertTrue(abs(sweepDegrees(minor) - 180.0) < 1e-2)
        assertTrue(abs(sweepDegrees(major) - 180.0) < 1e-2)
        assertEquals(500000, minor.arc.mid.x)
        assertEquals(500000, major.arc.mid.x)
        assertEquals(-major.arc.mid.y, minor.arc.mid.y)
        assertEquals(500000, abs(minor.arc.mid.y))
    }

    @Test
    fun centerDragDegenerateAndOverflowAreInvalid() {
        assertNull(arcWithCenterAt(Point(3, 3), Point(3, 3), Point(500, 500), false))
        assertNull(arcWithCenterAt(Point(-2000000000, 0), Point(2000000000, 0), Point(0, 2000000000), true))
        assertNotNull(arcWithCenterAt(Point(-2000000000, 0), Point(2000000000, 0), Point(0, 2000000000), false))
    }

    @Test
    fun tangentStartDirectionIsParallelOverEndSweep() {
        val start = Point(250000, -130000)
        for (tangent in mutableListOf(RealPoint(1.0, 0.0), RealPoint(0.0, -1.0), RealPoint(3.0, 4.0), RealPoint(-5.0, 2.0))) {
            val unit = tangent / tangent.length
            for (degrees in 5 until 360 step 10) {
                for (radius in mutableListOf(3000.0, 400000.0, 90000000.0)) {
                    val a = degrees * PI / 180.0
                    val end = Point(
                        start.x + (radius * (unit.x * cos(a) - unit.y * sin(a))).rounded(),
                        start.y + (radius * (unit.x * sin(a) + unit.y * cos(a))).rounded(),
                    )
                    val sol = assertNotNull(arcWithTangent(start, tangent, end))
                    checkConsistent(sol, start, end, 2.0)
                    val radial = (start.toReal() - sol.center) / sol.radius
                    val travel = radial.perpendicular * orientation(sol).toDouble()
                    assertTrue(abs(radial.dot(unit) * sol.radius) < 1.0)
                    assertTrue(travel.dot(unit) > 0.999999)
                }
            }
        }
    }

    @Test
    fun tangentSweepIsTwiceTheChordAngle() {
        val start = Point(0, 0)
        assertTrue(abs(sweepDegrees(assertNotNull(arcWithTangent(start, RealPoint(1.0, 0.0), Point(100000, 100000)))) - 90.0) < 1e-2)
        assertTrue(abs(sweepDegrees(assertNotNull(arcWithTangent(start, RealPoint(1.0, 0.0), Point(-100000, 100000)))) - 270.0) < 1e-2)
    }

    @Test
    fun tangentSideFollowsEndSide() {
        val left = assertNotNull(arcWithTangent(Point(0, 0), RealPoint(1.0, 0.0), Point(100000, 100000)))
        val right = assertNotNull(arcWithTangent(Point(0, 0), RealPoint(1.0, 0.0), Point(100000, -100000)))
        assertTrue(left.center.y > 0.0)
        assertTrue(right.center.y < 0.0)
        assertEquals(right.arc.mid.x, left.arc.mid.x)
        assertEquals(-right.arc.mid.y, left.arc.mid.y)
    }

    @Test
    fun tangentDegenerateIsInvalid() {
        assertNull(arcWithTangent(Point(0, 0), RealPoint(1.0, 0.0), Point(500000, 0)))
        assertNull(arcWithTangent(Point(0, 0), RealPoint(1.0, 0.0), Point(-500000, 0)))
        assertNull(arcWithTangent(Point(0, 0), RealPoint(0.0, 0.0), Point(500000, 500000)))
        assertNull(arcWithTangent(Point(10, 10), RealPoint(1.0, 1.0), Point(10, 10)))
        assertNull(arcWithTangent(Point(0, 0), RealPoint(1.0, 1.0), Point(500000, 500000)))
    }
}

private fun dist(a: Point, b: RealPoint) = (a.toReal() - b).length

private fun dist(a: RealPoint, b: RealPoint) = (a - b).length

private fun dist(a: Point, b: Point) = (a - b).toReal().length

private fun sweepDegrees(sol: ArcSolution): Double {
    val s = sol.arc.start.toReal() - sol.center
    val m = sol.arc.mid.toReal() - sol.center
    return 2.0 * abs(atan2(s.cross(m), s.dot(m))) * 180.0 / PI
}

private fun orientation(sol: ArcSolution): Int {
    val s = sol.arc.start.toReal() - sol.center
    val m = sol.arc.mid.toReal() - sol.center
    return if (s.cross(m) > 0.0) 1 else -1
}

private fun checkConsistent(sol: ArcSolution, start: Point, end: Point, tol: Double = 1.5) {
    assertEquals(start, sol.arc.start)
    assertEquals(end, sol.arc.end)
    assertTrue(abs(dist(sol.arc.start, sol.center) - sol.radius) < tol)
    assertTrue(abs(dist(sol.arc.end, sol.center) - sol.radius) < tol)
    assertTrue(abs(dist(sol.arc.mid, sol.center) - sol.radius) < tol)
    assertTrue(abs(dist(sol.arc.mid, sol.arc.start) - dist(sol.arc.mid, sol.arc.end)) < tol)
}
