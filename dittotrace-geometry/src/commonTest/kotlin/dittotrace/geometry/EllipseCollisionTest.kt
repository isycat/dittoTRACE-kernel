package dittotrace.geometry

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EllipseCollisionTest {
    @Test
    fun collideSegmentThroughClosedEllipse() {
        val e = Ellipse.of(Point(0, 0), 500, 300, Angle(0.0))
        val s = Segment(Point(-1000, 0), Point(1000, 0))
        val contact = Contact()
        assertTrue(e.collides(s, 0, contact))
        assertEquals(0, contact.distance)
    }

    @Test
    fun collideSegmentEndpointInsideClosedEllipse() {
        val e = Ellipse.of(Point(0, 0), 500, 300, Angle(0.0))
        val s = Segment(Point(0, 0), Point(2000, 0))
        val contact = Contact()
        assertTrue(e.collides(s, 0, contact))
        assertEquals(0, contact.distance)
    }

    @Test
    fun collideSegmentOutsideFar() {
        val e = Ellipse.of(Point(0, 0), 500, 300, Angle(0.0))
        val s = Segment(Point(10000, 10000), Point(20000, 20000))
        assertFalse(e.collides(s, 100))
    }

    @Test
    fun collideSegmentNearMissWithinClearance() {
        val e = Ellipse.of(Point(0, 0), 500, 300, Angle(0.0))
        val s = Segment(Point(-1000, 350), Point(1000, 350))
        assertFalse(e.collides(s, 40))
        val contact = Contact()
        assertTrue(e.collides(s, 60, contact))
        assertTrue(abs(contact.distance - 50) <= 2)
    }

    @Test
    fun collideDegenerateSegmentAtCenter() {
        val e = Ellipse.of(Point(0, 0), 500, 300, Angle(0.0))
        val s = Segment(Point(0, 0), Point(0, 0))
        assertTrue(e.collides(s, 0))
    }

    @Test
    fun collideDegenerateSegmentFarAway() {
        val e = Ellipse.of(Point(0, 0), 500, 300, Angle(0.0))
        val s = Segment(Point(5000, 5000), Point(5000, 5000))
        assertFalse(e.collides(s, 100))
    }

    @Test
    fun collideSegmentVsRotatedEllipse() {
        val e = Ellipse.of(Point(0, 0), 500, 300, Angle(90.0))
        val yAxis = Segment(Point(0, -1000), Point(0, 1000))
        assertTrue(e.collides(yAxis, 0))
        val crossing = Segment(Point(-1000, 350), Point(1000, 350))
        assertTrue(e.collides(crossing, 0))
    }

    @Test
    fun collideSegmentVsArcUpperHalf() {
        val arc = Ellipse.arc(Point(0, 0), 500, 300, Angle(0.0), Angle(0.0) to Angle(180.0))
        val crossing = Segment(Point(300, -500), Point(300, 500))
        assertTrue(arc.collides(crossing, 0))
        val lower = Segment(Point(-600, -100), Point(600, -100))
        assertFalse(arc.collides(lower, 50))
        assertTrue(arc.collides(lower, 150))
    }

    @Test
    fun collideCircleDegenerateAgreesWithShapeCircle() {
        val r = 1000
        val e = Ellipse.of(Point(0, 0), r, r, Angle(0.0))
        val c = Disc(Point(0, 0), r)
        val segments = listOf(
            Segment(Point(2000, 0), Point(2500, 0)),
            Segment(Point(-2000, 0), Point(2000, 0)),
            Segment(Point(1100, 1100), Point(2000, 2000)),
            Segment(Point(500, 500), Point(800, 800)),
        )
        for (s in segments) {
            assertEquals(c.collides(s, 0), e.collides(s, 0))
            assertEquals(c.collides(s, 100), e.collides(s, 100))
        }
    }

    @Test
    fun collideEllipseVsCircleOverlap() {
        val e = Ellipse.of(Point(0, 0), 500, 300, Angle(0.0))
        val c = Disc(Point(400, 0), 200)
        assertTrue(e.collides(c, 0))
    }

    @Test
    fun collideEllipseVsCircleDisjoint() {
        val e = Ellipse.of(Point(0, 0), 500, 300, Angle(0.0))
        val c = Disc(Point(2000, 2000), 100)
        assertFalse(e.collides(c, 0))
    }

    @Test
    fun collideEllipseVsRectContainsEllipse() {
        val e = Ellipse.of(Point(0, 0), 500, 300, Angle(0.0))
        val r = Rectangle(Point(-2000, -2000), Point(4000, 4000))
        assertTrue(e.collides(r, 0))
    }

    @Test
    fun collideEllipseVsRectDisjoint() {
        val e = Ellipse.of(Point(0, 0), 500, 300, Angle(0.0))
        val r = Rectangle(Point(2000, 2000), Point(100, 100))
        assertFalse(e.collides(r, 0))
    }

    @Test
    fun collideEllipseVsRectEdgeIntersects() {
        val e = Ellipse.of(Point(0, 0), 500, 300, Angle(0.0))
        val r = Rectangle(Point(400, -100), Point(400, 200))
        assertTrue(e.collides(r, 0))
    }

    @Test
    fun collideEllipseVsLineChainIntersects() {
        val e = Ellipse.of(Point(0, 0), 500, 300, Angle(0.0))
        val chain = Polyline()
        chain.add(Point(-1000, 100))
        chain.add(Point(1000, 100))
        chain.add(Point(1000, 500))
        assertTrue(e.collides(chain, 0))
    }

    @Test
    fun collideEllipseInsideClosedChain() {
        val chain = Polyline()
        chain.add(Point(-2000, -2000))
        chain.add(Point(2000, -2000))
        chain.add(Point(2000, 2000))
        chain.add(Point(-2000, 2000))
        chain.isClosed = true
        val e = Ellipse.of(Point(0, 0), 500, 300, Angle(0.0))
        assertTrue(e.collides(chain, 0))
    }

    @Test
    fun collideEllipseVsArcOverlap() {
        val e = Ellipse.of(Point(0, 0), 500, 300, Angle(0.0))
        val arc = Arc.about(Point(0, 0), Point(400, 0), Angle(180.0), 0)
        assertTrue(e.collides(arc, 0))
    }

    @Test
    fun collideEllipseVsEllipseOverlap() {
        val a = Ellipse.of(Point(0, 0), 500, 300, Angle(0.0))
        val b = Ellipse.of(Point(400, 0), 400, 200, Angle(0.0))
        assertTrue(a.collides(b, 0))
    }

    @Test
    fun collideEllipseVsEllipseDisjoint() {
        val a = Ellipse.of(Point(0, 0), 500, 300, Angle(0.0))
        val b = Ellipse.of(Point(3000, 3000), 400, 200, Angle(0.0))
        assertFalse(a.collides(b, 0))
    }

    @Test
    fun collideEllipseInsideAnotherEllipse() {
        val big = Ellipse.of(Point(0, 0), 2000, 1500, Angle(0.0))
        val small = Ellipse.of(Point(0, 0), 200, 100, Angle(0.0))
        assertTrue(big.collides(small, 0))
    }

    @Test
    fun collideEllipseVsRect() {
        val e = Ellipse.of(Point(0, 0), 500, 300, Angle.ZERO)
        val r = Rectangle(Point(400, 0), Point(200, 200))
        val contact = Contact()
        assertTrue(e.collides(r, 0, contact))
        assertEquals(0, contact.distance)
    }

    @Test
    fun crossCheckSegmentCollideAgainstTessellation() {
        val random = Random(9999)
        fun centerDist() = random.nextInt(-5000, 5000 + 1)
        fun radiusDist() = random.nextInt(100, 1500 + 1)
        fun angleDist() = random.nextDouble(0.0, 360.0)
        fun segDist() = random.nextInt(-8000, 8000 + 1)
        val n = 5000
        val clearance = 50
        var mismatches = 0
        repeat(n) {
            val ec = Point(centerDist(), centerDist())
            val r1 = radiusDist()
            val r2 = radiusDist()
            val rot = Angle(angleDist())
            val e = Ellipse.of(ec, r1, r2, rot)
            val s = Segment(Point(segDist(), segDist()), Point(segDist(), segDist()))
            val analyticCollide = e.collides(s, clearance)
            val chain = e.toPolyline(2)
            var bruteCollide = chain.collides(s, clearance)
            if (!bruteCollide && !e.isArc) {
                if (e.contains(s.a) || e.contains(s.b)) {
                    bruteCollide = true
                }
            }
            if (analyticCollide != bruteCollide) {
                mismatches++
            }
        }
        assertTrue(mismatches <= n / 100)
    }
}
