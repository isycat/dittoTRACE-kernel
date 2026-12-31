package dittotrace.geometry

import dittotrace.maths.cos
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
            val brute = bruteForceEllipseBBox(e)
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
            val e = Ellipse.arc(center, r1, r2, rot, start to end)
            val analytic = e.box
            val brute = bruteForceEllipseBBox(e)
            if (!areClose(analytic, brute)) failures++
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
        val arc = Ellipse.arc(Point(0, 0), r, r, Angle(0.0), Angle(0.0) to Angle(180.0))
        assertClose(PI * r, arc.length, 1e-6)
    }

    @Test
    fun quarterCircleArcLength() {
        val r = 1000
        val arc = Ellipse.arc(Point(0, 0), r, r, Angle(0.0), Angle(0.0) to Angle(90.0))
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
        val arc = Ellipse.arc(Point(0, 0), 500, 300, Angle(0.0), Angle(0.0) to Angle(180.0))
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
        val arc = Ellipse.arc(Point(0, 0), 1000, 500, Angle(0.0), Angle(0.0) to Angle(180.0))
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
        var arc = Ellipse.arc(Point(0, 0), 500, 300, Angle(0.0), Angle(30.0) to Angle(150.0))
        arc = arc.mirrored(Point(0, 0), Flip.LEFT_RIGHT)
        assertClose(30.0, arc.startAngle.degrees, 1e-6)
        assertClose(150.0, arc.endAngle.degrees, 1e-6)
    }

    @Test
    fun mirrorArcAsymmetricSwapsSweep() {
        var arc = Ellipse.arc(Point(0, 0), 500, 300, Angle(0.0), Angle(20.0) to Angle(80.0))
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
    fun normalizeArcAnglesOnSwap() {
        val e = Ellipse.arc(Point(0, 0), 20, 50, Angle(0.0), Angle(30.0) to Angle(120.0))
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
        val e = Ellipse.arc(Point(0, 0), 100, 50, Angle(0.0), Angle(0.0) to Angle(360.0))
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
}

private fun bruteForceEllipseBBox(ellipse: Ellipse, nSamples: Int = 10000): Box {
    val center = ellipse.center
    val rotation = ellipse.rotation
    val a = ellipse.majorRadius.toDouble()
    val b = ellipse.minorRadius.toDouble()
    val cp = cos(rotation.radians)
    val sp = sin(rotation.radians)
    val tStart = if (ellipse.isArc) ellipse.startAngle.radians else 0.0
    var tEnd = if (ellipse.isArc) ellipse.endAngle.radians else 2.0 * PI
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

/** Whether no side of the two boxes is more than 2 apart. */
private fun areClose(a: Box, b: Box): Boolean =
    listOf(a.left - b.left, a.right - b.right, a.top - b.top, a.bottom - b.bottom).all { abs(it) <= 2 }
