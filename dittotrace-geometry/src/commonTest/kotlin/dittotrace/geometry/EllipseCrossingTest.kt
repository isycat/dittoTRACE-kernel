package dittotrace.geometry

import dittotrace.maths.rounded
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EllipseCrossingTest {
    @Test
    fun intersectEllipseWithEllipse() {
        val first = Ellipse.of(Point(0, 0), 2000000, 1000000, Angle.ZERO)
        val second = Ellipse.of(Point(0, 0), 2000000, 1000000, Angle.QUARTER)
        val points = first.crossings(second)
        assertEquals(4, points.size)
        val offset = (2000000.0 / sqrt(5.0)).rounded()
        for (sx in listOf(-1, 1)) {
            for (sy in listOf(-1, 1)) {
                assertTrue(
                    containsPointNear(points, Point(sx * offset, sy * offset)),
                    "no crossing near " + sx * offset + ", " + sy * offset,
                )
            }
        }
    }

    @Test
    fun intersectEllipseWithOffsetCircle() {
        val ellipse = Ellipse.of(Point(0, 0), 2000000, 1000000, Angle.ZERO)
        val circle = Circle(Point(0, 300000), 1500000)
        val points = ellipse.crossings(circle)
        assertEquals(4, points.size)
        for (point in points) {
            assertTrue(ellipse.squaredDistanceTo(point, true) <= 4, "point " + point.x + ", " + point.y + " is off the ellipse")
            val radial = abs(circle.center.distanceTo(point) - circle.radius)
            assertTrue(radial <= 2.0, "point " + point.x + ", " + point.y + " is off the circle")
        }
    }

    @Test
    fun intersectEllipseWithSegment() {
        val ellipse = Ellipse.of(Point(0, 0), 2000000, 1000000, Angle.ZERO)
        val seg = Segment(Point(-3000000, 0), Point(3000000, 0))
        val points = ellipse.crossings(seg)
        assertEquals(2, points.size)
        assertTrue(containsPointNear(points, Point(-2000000, 0)))
        assertTrue(containsPointNear(points, Point(2000000, 0)))
    }

    @Test
    fun intersectEllipseWithEllipticalArc() {
        val ellipse = Ellipse.of(Point(0, 0), 2000000, 1000000, Angle.ZERO)
        val arc = Ellipse.arc(Point(0, 0), 2000000, 1000000, Angle.QUARTER, Angle.ZERO to Angle.QUARTER)
        val points = ellipse.crossings(arc)
        val offset = (2000000.0 / sqrt(5.0)).rounded()
        assertEquals(1, points.size)
        assertTrue(containsPointNear(points, Point(-offset, offset)))
    }

    @Test
    fun intersectionVisitorHandlesEllipses() {
        val first = Ellipse.of(Point(0, 0), 2000000, 1000000, Angle.ZERO)
        val second = Ellipse.of(Point(0, 0), 2000000, 1000000, Angle.QUARTER)
        val circle = Circle(Point(0, 300000), 1500000)
        assertEquals(4, first.meetings(second).size)
        assertEquals(4, first.meetings(circle).size)
        assertEquals(4, circle.meetings(first).size)
    }
}

private fun containsPointNear(points: List<Point>, expected: Point): Boolean = points.any { it.distanceTo(expected) <= 2 }
