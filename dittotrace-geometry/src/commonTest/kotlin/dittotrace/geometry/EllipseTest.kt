package dittotrace.geometry

import dittotrace.maths.cos
import dittotrace.maths.rounded
import dittotrace.maths.sin
import dittotrace.testkit.assertClose
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EllipseTest {
    @Test
    fun constructorSwapsMajorMinor() {
        var e = Ellipse.of(Point(0, 0), 100, 300, Angle(0.0))
        assertEquals(300, e.majorRadius)
        assertEquals(100, e.minorRadius)
        assertClose(90.0, e.rotation.degrees, 1e-6)
    }

    @Test
    fun constructorClampsDegenerate() {
        val e1 = Ellipse.of(Point(0, 0), 0, 100, Angle(0.0))
        assertTrue(e1.majorRadius >= 1)
        assertTrue(e1.minorRadius >= 1)
        val e2 = Ellipse.of(Point(0, 0), 100, 0, Angle(0.0))
        assertTrue(e2.majorRadius >= 1)
        assertTrue(e2.minorRadius >= 1)
        val e3 = Ellipse.of(Point(0, 0), -10, 100, Angle(0.0))
        assertTrue(e3.majorRadius >= 1)
        assertTrue(e3.minorRadius >= 1)
    }

    @Test
    fun axisAlignedEllipseBBox() {
        val e = Ellipse.of(Point(1000, 2000), 500, 300, Angle(0.0))
        val bbox = e.box
        assertEquals(500, bbox.left)
        assertEquals(1500, bbox.right)
        assertEquals(1700, bbox.top)
        assertEquals(2300, bbox.bottom)
    }

    @Test
    fun rotatedEllipseBBoxAt45Degrees() {
        val a = 500
        val b = 300
        val e = Ellipse.of(Point(0, 0), a, b, Angle(45.0))
        val bbox = e.box
        val expected = sqrt((a.toDouble() * a + b.toDouble() * b) / 2.0)
        assertTrue(abs(bbox.width / 2.0 - expected) <= 2.0)
        assertTrue(abs(bbox.height / 2.0 - expected) <= 2.0)
    }

    @Test
    fun randomClosedEllipseBBoxVsBruteForce() {
        val random = Random(42)
        fun centerDist() = random.nextInt(-10000, 10000 + 1)
        fun radiusDist() = random.nextInt(50, 2000 + 1)
        fun angleDist() = random.nextDouble(0.0, 360.0)
        val n = 1000
        for (i in 0 until n) {
            val center = Point(centerDist(), centerDist())
            val (r2, r1) = listOf(radiusDist(), radiusDist()).sorted()
            val rot = Angle(angleDist())
            val e = Ellipse.of(center, r1, r2, rot)
            val analytic = e.box
            val brute = bruteForceEllipseBBox(center, r1, r2, rot, Angle(0.0), Angle(360.0), false)
            assertTrue(abs(analytic.left - brute.left) <= 2)
            assertTrue(abs(analytic.right - brute.right) <= 2)
            assertTrue(abs(analytic.top - brute.top) <= 2)
            assertTrue(abs(analytic.bottom - brute.bottom) <= 2)
        }
    }

    @Test
    fun randomEllipticalArcBBoxVsBruteForce() {
        val random = Random(1337)
        fun centerDist() = random.nextInt(-10000, 10000 + 1)
        fun radiusDist() = random.nextInt(50, 2000 + 1)
        fun angleDist() = random.nextDouble(0.0, 360.0)
        fun sweepDist() = random.nextDouble(10.0, 350.0)
        val n = 1000
        var failures = 0
        for (i in 0 until n) {
            val center = Point(centerDist(), centerDist())
            val (r2, r1) = listOf(radiusDist(), radiusDist()).sorted()
            val rot = Angle(angleDist())
            val start = Angle(angleDist())
            val end = Angle(start.degrees + sweepDist())
            val e = Ellipse.arc(center, r1, r2, rot, start, end)
            val analytic = e.box
            val brute = bruteForceEllipseBBox(center, r1, r2, rot, start, end, true)
            if (abs(analytic.left - brute.left) > 2 || abs(analytic.right - brute.right) > 2 || abs(analytic.top - brute.top) > 2 ||
                abs(analytic.bottom - brute.bottom) > 2
            ) {
                failures++
            }
        }
        assertEquals(0, failures)
    }

    @Test
    fun circlePerimeterViaRamanujan() {
        val r = 1000
        val e = Ellipse.of(Point(0, 0), r, r, Angle(0.0))
        assertClose(2.0 * PI * r, e.length, 1e-9)
    }

    @Test
    fun ellipsePerimeterMatchesHighResIntegration() {
        val a = 1000.0
        val b = 500.0
        val n = 200000
        var sum = 0.0
        val h = 2.0 * PI / n
        for (i in 0 until n) {
            val t0 = i * h
            val t1 = (i + 1) * h
            fun f(t: Double): Double {
                val s = sin(t)
                val c = cos(t)
                return sqrt(a * a * s * s + b * b * c * c)
            }
            sum += (t1 - t0) * (f(t0) + 4 * f(0.5 * (t0 + t1)) + f(t1)) / 6.0
        }
        val e = Ellipse.of(Point(0, 0), a.toInt(), b.toInt(), Angle(30.0))
        assertClose(sum, e.length, 1e-4)
    }

    @Test
    fun semiCircleArcLength() {
        val r = 1000
        val arc = Ellipse.arc(Point(0, 0), r, r, Angle(0.0), Angle(0.0), Angle(180.0))
        assertClose(PI * r, arc.length, 1e-6)
    }

    @Test
    fun quarterCircleArcLength() {
        val r = 1000
        val arc = Ellipse.arc(Point(0, 0), r, r, Angle(0.0), Angle(0.0), Angle(90.0))
        assertClose(0.5 * PI * r, arc.length, 1e-6)
    }

    @Test
    fun pointInsideClosedAxisAligned() {
        val e = Ellipse.of(Point(0, 0), 500, 300, Angle(0.0))
        assertTrue(e.contains(Point(0, 0)))
        assertTrue(e.contains(Point(400, 0)))
        assertTrue(e.contains(Point(0, 200)))
        assertFalse(e.contains(Point(501, 0)))
        assertFalse(e.contains(Point(0, 301)))
        assertFalse(e.contains(Point(500, 300)))
    }

    @Test
    fun pointInsideRotatedEllipse() {
        val e = Ellipse.of(Point(0, 0), 500, 300, Angle(90.0))
        assertTrue(e.contains(Point(0, 499)))
        assertTrue(e.contains(Point(299, 0)))
        assertFalse(e.contains(Point(0, 501)))
        assertFalse(e.contains(Point(301, 0)))
    }

    @Test
    fun pointInsideArcAlwaysFalse() {
        val arc = Ellipse.arc(Point(0, 0), 500, 300, Angle(0.0), Angle(0.0), Angle(180.0))
        assertFalse(arc.contains(Point(0, 0)))
        assertFalse(arc.contains(Point(100, 50)))
    }

    @Test
    fun squaredDistanceCircleAgreesWithRadialDistance() {
        val r = 1000
        val c = Ellipse.of(Point(0, 0), r, r, Angle(0.0))
        val p = Point(2000, 0)
        val expected = 1000.0
        val got = sqrt(c.squaredDistanceTo(p, true).toDouble())
        assertTrue(abs(got - expected) <= 1.0)
    }

    @Test
    fun squaredDistanceZeroInsideClosedEllipse() {
        val e = Ellipse.of(Point(0, 0), 500, 300, Angle(30.0))
        assertEquals(0L, e.squaredDistanceTo(Point(0, 0), false))
    }

    @Test
    fun squaredDistanceOutlineOnlyReturnsBoundaryDist() {
        val a = 500
        val b = 300
        val e = Ellipse.of(Point(0, 0), a, b, Angle(0.0))
        val d = sqrt(e.squaredDistanceTo(Point(0, 0), true).toDouble())
        assertTrue(abs(d - b) <= 2.0)
    }

    @Test
    fun convertToPolylineClosedEllipseIsClosed() {
        val e = Ellipse.of(Point(0, 0), 500, 300, Angle(0.0))
        val chain = e.toPolyline(5)
        assertTrue(chain.isClosed)
        assertTrue(chain.size > 8)
    }

    @Test
    fun convertToPolylineArcIsOpenWithCorrectEndpoints() {
        val arc = Ellipse.arc(Point(0, 0), 1000, 500, Angle(0.0), Angle(0.0), Angle(180.0))
        val chain = arc.toPolyline(5)
        assertFalse(chain.isClosed)
        assertTrue((chain[0] - Point(1000, 0)).length <= 2)
        assertTrue((chain.last() - Point(-1000, 0)).length <= 2)
    }

    @Test
    fun convertToPolylineAllPointsWithinMaxError() {
        val maxErr = 10
        val e = Ellipse.of(Point(0, 0), 2000, 800, Angle(37.5))
        val chain = e.toPolyline(maxErr)
        var maxObserved = 0
        for (i in 0 until chain.size) {
            val d = sqrt(e.squaredDistanceTo(chain[i], true).toDouble())
            maxObserved = maxOf(maxObserved, ceil(d).toInt())
        }
        assertTrue(maxObserved <= maxErr + 2)
    }

    @Test
    fun convertToPolylineTighterErrorYieldsMorePoints() {
        val e = Ellipse.of(Point(0, 0), 1000, 600, Angle(0.0))
        val coarse = e.toPolyline(50).size
        val fine = e.toPolyline(5).size
        assertTrue(fine > coarse)
    }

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
        val arc = Ellipse.arc(Point(0, 0), 500, 300, Angle(0.0), Angle(0.0), Angle(180.0))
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
    fun rotateByFullTurnPreservesBBox() {
        var e = Ellipse.of(Point(100, 200), 500, 300, Angle(30.0))
        val before = e.box
        e = e.rotated(Angle(360.0), Point(0, 0))
        val after = e.box
        assertTrue(abs(before.left - after.left) <= 2)
        assertTrue(abs(before.right - after.right) <= 2)
        assertTrue(abs(before.top - after.top) <= 2)
        assertTrue(abs(before.bottom - after.bottom) <= 2)
    }

    @Test
    fun rotateCircleAboutCenterIsBBoxInvariant() {
        var c = Ellipse.of(Point(0, 0), 1000, 1000, Angle(0.0))
        val before = c.box
        c = c.rotated(Angle(47.5), Point(0, 0))
        val after = c.box
        assertTrue(abs(before.left - after.left) <= 2)
        assertTrue(abs(before.right - after.right) <= 2)
        assertTrue(abs(before.top - after.top) <= 2)
        assertTrue(abs(before.bottom - after.bottom) <= 2)
    }

    @Test
    fun rotateAboutNonCenterTranslatesAndRotates() {
        var e = Ellipse.of(Point(0, 0), 500, 300, Angle(0.0))
        e = e.rotated(Angle(180.0), Point(1000, 0))
        assertTrue(abs(e.center.x - 2000) <= 1)
        assertTrue(abs(e.center.y - 0) <= 1)
        assertClose(-180.0, e.rotation.degrees, 1e-6)
    }

    @Test
    fun mirrorLeftRightFlipsCenter() {
        var e = Ellipse.of(Point(100, 200), 500, 300, Angle(30.0))
        e = e.mirrored(Point(1000, 0), Flip.LEFT_RIGHT)
        assertEquals(1900, e.center.x)
        assertEquals(200, e.center.y)
        assertClose(-30.0, e.rotation.degrees, 1e-6)
    }

    @Test
    fun mirrorTopBottomFlipsCenter() {
        var e = Ellipse.of(Point(100, 200), 500, 300, Angle(30.0))
        e = e.mirrored(Point(0, 500), Flip.TOP_BOTTOM)
        assertEquals(100, e.center.x)
        assertEquals(800, e.center.y)
        assertClose(-30.0, e.rotation.degrees, 1e-6)
    }

    @Test
    fun mirrorLeftRightTwiceIsIdentity() {
        var e = Ellipse.of(Point(100, 200), 500, 300, Angle(45.0))
        val origCenter = e.center
        val origRotation = e.rotation.degrees
        e = e.mirrored(Point(1234, 5678), Flip.LEFT_RIGHT)
        e = e.mirrored(Point(1234, 5678), Flip.LEFT_RIGHT)
        assertEquals(origCenter.x, e.center.x)
        assertEquals(origCenter.y, e.center.y)
        assertClose(origRotation, e.rotation.degrees, 1e-6)
    }

    @Test
    fun mirrorTopBottomTwiceIsIdentity() {
        var e = Ellipse.of(Point(100, 200), 500, 300, Angle(45.0))
        val origCenter = e.center
        val origRotation = e.rotation.degrees
        e = e.mirrored(Point(1234, 5678), Flip.TOP_BOTTOM)
        e = e.mirrored(Point(1234, 5678), Flip.TOP_BOTTOM)
        assertEquals(origCenter.x, e.center.x)
        assertEquals(origCenter.y, e.center.y)
        assertClose(origRotation, e.rotation.degrees, 1e-6)
    }

    @Test
    fun mirrorArcSwapsAndReflectsSweep() {
        var arc = Ellipse.arc(Point(0, 0), 500, 300, Angle(0.0), Angle(30.0), Angle(150.0))
        arc = arc.mirrored(Point(0, 0), Flip.LEFT_RIGHT)
        assertClose(30.0, arc.startAngle.degrees, 1e-6)
        assertClose(150.0, arc.endAngle.degrees, 1e-6)
    }

    @Test
    fun mirrorArcAsymmetricSwapsSweep() {
        var arc = Ellipse.arc(Point(0, 0), 500, 300, Angle(0.0), Angle(20.0), Angle(80.0))
        arc = arc.mirrored(Point(0, 0), Flip.LEFT_RIGHT)
        assertClose(100.0, arc.startAngle.degrees, 1e-6)
        assertClose(160.0, arc.endAngle.degrees, 1e-6)
    }

    @Test
    fun formatContainsExpectedFields() {
        val e = Ellipse.of(Point(100, 200), 500, 300, Angle(30.0))
        val text = e.toString()
        for (number in listOf("100", "200", "500", "300")) assertTrue(number in text, text)
    }

    @Test
    fun fuzzRandomEllipsesInvariantsAndDeterminism() {
        val random = Random(12345)
        fun centerDist() = random.nextInt(-10000, 10000 + 1)
        fun radiusDist() = random.nextInt(50, 2000 + 1)
        fun angleDist() = random.nextDouble(0.0, 360.0)
        fun ptDist() = random.nextInt(-15000, 15000 + 1)
        val n = 10000
        var determinismFailures = 0
        for (i in 0 until n) {
            val center = Point(centerDist(), centerDist())
            val r1 = radiusDist()
            val r2 = radiusDist()
            val rot = Angle(angleDist())
            val e = Ellipse.of(center, r1, r2, rot)
            assertTrue(e.majorRadius >= e.minorRadius)
            assertTrue(e.minorRadius > 0)
            val bbox = e.box
            assertTrue(bbox.width > 0)
            assertTrue(bbox.height > 0)
            val testPt = Point(ptDist(), ptDist())
            val d1 = e.squaredDistanceTo(testPt, false)
            val d2 = e.squaredDistanceTo(testPt, false)
            val d3 = e.squaredDistanceTo(testPt, false)
            if (d1 != d2 || d2 != d3) {
                determinismFailures++
            }
            if (!e.isArc && e.contains(testPt)) {
                assertEquals(0L, e.squaredDistanceTo(testPt, false))
            }
        }
        assertEquals(0, determinismFailures)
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
        for (i in 0 until n) {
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

    @Test
    fun normalizeArcAnglesOnSwap() {
        val e = Ellipse.arc(Point(0, 0), 20, 50, Angle(0.0), Angle(30.0), Angle(120.0))
        assertEquals(50, e.majorRadius)
        assertEquals(20, e.minorRadius)
        assertClose(90.0, e.rotation.degrees, 1e-6)
        assertClose(-60.0, e.startAngle.degrees, 1e-6)
        assertClose(30.0, e.endAngle.degrees, 1e-6)
        val sweep = e.endAngle.degrees - e.startAngle.degrees
        assertClose(90.0, sweep, 1e-6)
    }

    @Test
    fun normalizeClosedEllipseNoAngleShift() {
        val e = Ellipse.of(Point(0, 0), 20, 50, Angle(0.0))
        assertEquals(50, e.majorRadius)
        assertEquals(20, e.minorRadius)
        assertClose(90.0, e.rotation.degrees, 1e-6)
        assertFalse(e.isArc)
    }

    @Test
    fun fullSweepAngleInSweep() {
        val e = Ellipse.arc(Point(0, 0), 100, 50, Angle(0.0), Angle(0.0), Angle(360.0))
        assertTrue(e.collides(Segment(Point(100, 0), Point(100, 0)), 1))
        assertTrue(e.collides(Segment(Point(0, 50), Point(0, 50)), 1))
        assertTrue(e.collides(Segment(Point(-100, 0), Point(-100, 0)), 1))
        assertTrue(e.collides(Segment(Point(0, -50), Point(0, -50)), 1))
    }

    @Test
    fun cacheConsistencyAfterSetRotation() {
        var e = Ellipse.of(Point(0, 0), 100, 50, Angle(0.0))
        val box0 = e.box.inflated(0)
        e = Ellipse.of(e.center, e.majorRadius, e.minorRadius, Angle(90.0))
        val box90 = e.box.inflated(0)
        assertEquals(box90.height, box0.width)
        assertEquals(box90.width, box0.height)
    }

    @Test
    fun cacheConsistencyAfterSetMajorRadius() {
        var e = Ellipse.of(Point(0, 0), 100, 50, Angle(0.0))
        val box1 = e.box.inflated(0)
        e = Ellipse.of(e.center, 200, e.minorRadius, e.rotation)
        val box2 = e.box.inflated(0)
        assertEquals(box1.width * 2, box2.width)
        assertEquals(box1.height, box2.height)
    }

    @Test
    fun pointInsideAfterRotationChange() {
        var e = Ellipse.of(Point(0, 0), 100, 30, Angle(0.0))
        assertTrue(e.contains(Point(80, 0)))
        assertFalse(e.contains(Point(0, 80)))
        e = Ellipse.of(e.center, e.majorRadius, e.minorRadius, Angle(90.0))
        assertFalse(e.contains(Point(80, 0)))
        assertTrue(e.contains(Point(0, 80)))
    }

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
        val arc = Ellipse.arc(Point(0, 0), 2000000, 1000000, Angle.QUARTER, Angle.ZERO, Angle.QUARTER)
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

private fun bruteForceEllipseBBox(
    center: Point,
    majorR: Int,
    minorR: Int,
    rotation: Angle,
    startAngle: Angle,
    endAngle: Angle,
    isArc: Boolean,
    nSamples: Int = 10000,
): Box {
    val a = majorR.toDouble()
    val b = minorR.toDouble()
    val cp = cos(rotation.radians)
    val sp = sin(rotation.radians)
    val tStart = if (isArc) startAngle.radians else 0.0
    var tEnd = if (isArc) endAngle.radians else 2.0 * PI
    if (tEnd < tStart) {
        tEnd += 2.0 * PI
    }
    var minX = Double.MAX_VALUE
    var maxX = -Double.MAX_VALUE
    var minY = Double.MAX_VALUE
    var maxY = -Double.MAX_VALUE
    for (i in 0..nSamples) {
        val t = tStart + (tEnd - tStart) * i / nSamples
        val ct = cos(t)
        val st = sin(t)
        val x = center.x + a * ct * cp - b * st * sp
        val y = center.y + a * ct * sp + b * st * cp
        minX = minOf(minX, x)
        maxX = maxOf(maxX, x)
        minY = minOf(minY, y)
        maxY = maxOf(maxY, y)
    }
    val ix = floor(minX).toInt()
    val iy = floor(minY).toInt()
    val ex = ceil(maxX).toInt()
    val ey = ceil(maxY).toInt()
    return Box(ix, iy, ex, ey)
}

private fun containsPointNear(points: List<Point>, expected: Point): Boolean = points.any { it.distanceTo(expected) <= 2 }
