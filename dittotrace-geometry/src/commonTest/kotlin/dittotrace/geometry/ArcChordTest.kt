package dittotrace.geometry

import dittotrace.maths.cos
import dittotrace.maths.rounded
import dittotrace.maths.sin
import dittotrace.testkit.assertClose
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ArcChordTest {
    @Test
    fun degenerateCases() {
        assertNull(ArcChord.of(Point(0, 0), Point(500000, 0), Point(1000000, 0)))
        assertNull(ArcChord.of(Point(0, 0), Point(500000, 500000), Point(0, 0)))
        assertNull(ArcChord.of(Point(100, 100), Point(100, 100), Point(100, 100)))
    }

    @Test
    fun quarterCircle() {
        val radius = 1000000
        val midCoord = (radius * sqrt(2.0) / 2.0).rounded()
        val start = Point(radius, 0)
        val mid = Point(midCoord, midCoord)
        val end = Point(0, radius)
        val params = assertNotNull(ArcChord.of(start, mid, end))
        assertClose(radius.toDouble(), params.radius, 0.1)
        assertClose(PI / 2.0, params.sweepRadians, 0.1)
        val center = params.center
        assertTrue(abs(center.x) < 1.0)
        assertTrue(abs(center.y) < 1.0)
        assertClose(radius * sqrt(2.0), params.length, 0.1)
        val expectedSagitta = radius * (1.0 - sqrt(2.0) / 2.0)
        assertClose(expectedSagitta, params.height, 0.1)
    }

    @Test
    fun semicircle() {
        val radius = 500000
        val start = Point(-radius, 0)
        val mid = Point(0, radius)
        val end = Point(radius, 0)
        val params = assertNotNull(ArcChord.of(start, mid, end))
        assertClose(radius.toDouble(), params.radius, 0.1)
        assertClose(PI, params.sweepRadians, 0.1)
        val center = params.center
        assertTrue(abs(center.x) < 1.0)
        assertTrue(abs(center.y) < 1.0)
        assertClose(2.0 * radius, params.length, 0.1)
        assertClose(radius.toDouble(), params.height, 0.1)
        assertTrue(abs(params.centerDistance) < 1.0)
    }

    @Test
    fun shallowArc() {
        val radius = 10000000
        val arcAngleRad = 10.0 * PI / 180.0
        val halfAngle = arcAngleRad / 2.0
        val start = Point((radius * cos(-halfAngle)).rounded(), (radius * sin(-halfAngle)).rounded())
        val mid = Point(radius, 0)
        val end = Point((radius * cos(halfAngle)).rounded(), (radius * sin(halfAngle)).rounded())
        val params = assertNotNull(ArcChord.of(start, mid, end))
        assertClose(radius.toDouble(), params.radius, 0.5)
        assertClose(arcAngleRad, params.sweepRadians, 1.0)
        val center = params.center
        assertTrue(abs(center.x) < 100.0)
        assertTrue(abs(center.y) < 100.0)
    }

    @Test
    fun startEndAngles() {
        val radius = 1000000
        val start = Point(radius, 0)
        val mid = Point(0, radius)
        val end = Point(-radius, 0)
        val params = assertNotNull(ArcChord.of(start, mid, end))
        val startAngle = params.startAngle
        assertClose(0.0, startAngle.degrees, 1.0)
        val endAngle = params.endAngle
        assertClose(180.0, abs(endAngle.degrees), 1.0)
    }

    @Test
    fun offsetCenter() {
        val cx = 1000000
        val cy = 1000000
        val radius = 500000
        val start = Point(cx + radius, cy)
        val midCoord = (radius * sqrt(2.0) / 2.0).rounded()
        val mid = Point(cx + midCoord, cy + midCoord)
        val end = Point(cx, cy + radius)
        val params = assertNotNull(ArcChord.of(start, mid, end))
        assertClose(radius.toDouble(), params.radius, 0.1)
        val center = params.center
        assertClose(cx.toDouble(), center.x, 0.1)
        assertClose(cy.toDouble(), center.y, 0.1)
    }

    @Test
    fun arcDirection() {
        val radius = 1000000
        val start = Point(radius, 0)
        val midCCW = Point(0, radius)
        val end = Point(-radius, 0)
        val paramsCCW = assertNotNull(ArcChord.of(start, midCCW, end))
        val midCW = Point(0, -radius)
        val paramsCW = assertNotNull(ArcChord.of(start, midCW, end))
        assertClose(radius.toDouble(), paramsCCW.radius, 0.1)
        assertClose(radius.toDouble(), paramsCW.radius, 0.1)
        assertClose(PI, paramsCCW.sweepRadians, 0.1)
        assertClose(PI, paramsCW.sweepRadians, 0.1)
        val normalCCW = paramsCCW.toCenter
        val normalCW = paramsCW.toCenter
        assertClose(-normalCW.y, normalCCW.y, 0.1)
    }

    @Test
    fun chordMidpoint() {
        val start = Point(0, 0)
        val mid = Point(500000, 500000)
        val end = Point(1000000, 0)
        val params = assertNotNull(ArcChord.of(start, mid, end))
        val chordMid = params.middle
        assertClose(500000.0, chordMid.x, 0.001)
        assertClose(0.0, chordMid.y, 0.001)
    }

    @Test
    fun unitVectorsNormalized() {
        val start = Point(123456, 789012)
        val mid = Point(500000, 900000)
        val end = Point(876543, 210987)
        val params = assertNotNull(ArcChord.of(start, mid, end))
        val u = params.along
        val uLen = sqrt(u.x * u.x + u.y * u.y)
        assertClose(1.0, uLen, 0.0001)
        val n = params.toCenter
        val nLen = sqrt(n.x * n.x + n.y * n.y)
        assertClose(1.0, nLen, 0.0001)
        val dot = u.x * n.x + u.y * n.y
        assertTrue(abs(dot) < 0.0001)
    }

    @Test
    fun majorArc() {
        val radius = 1000000
        val midCoord = (radius * sqrt(2.0) / 2.0).rounded()
        val start = Point(radius, 0)
        val mid = Point(-midCoord, -midCoord)
        val end = Point(0, radius)
        val params = assertNotNull(ArcChord.of(start, mid, end))
        assertClose(radius.toDouble(), params.radius, 0.5)
        assertClose(3.0 * PI / 2.0, params.sweepRadians, 1.0)
    }
}
