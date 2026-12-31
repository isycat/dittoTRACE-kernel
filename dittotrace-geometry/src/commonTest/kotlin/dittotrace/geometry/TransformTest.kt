package dittotrace.geometry

import dittotrace.testkit.assertClose
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class TransformTest {
    @Test
    fun identityApply() {
        val t = Transform()
        assertTrue(t.isIdentity)
        assertTrue(t.hasOneScale)
        val p = Point(12345, -6789)
        assertNear(p, t.apply(p), 0)
        assertNear(p, t.undo(p), 0)
    }

    @Test
    fun translateOnly() {
        val t = Transform(Point(100, 200), Angle.ZERO, 1.0, 1.0)
        assertFalse(t.isIdentity)
        assertNear(Point(100, 200), t.apply(Point(0, 0)), 0)
        assertNear(Point(150, 250), t.apply(Point(50, 50)), 0)
        assertNear(Point(0, 0), t.undo(Point(100, 200)), 0)
        assertNear(Point(50, 50), t.undo(Point(150, 250)), 0)
    }

    @Test
    fun rotateOnly() {
        val cases = mutableListOf(
            Case(Angle.ZERO, Point(100, 0), Point(100, 0)),
            Case(Angle.QUARTER, Point(100, 0), Point(0, -100)),
            Case(Angle.HALF, Point(100, 0), Point(-100, 0)),
            Case(Angle.THREE_QUARTER, Point(100, 0), Point(0, 100)),
        )
        for (c in cases) {
            val t = Transform(Point(0, 0), c.angle, 1.0, 1.0)
            assertNear(c.expected, t.apply(c.p), 1)
            assertNear(c.p, t.undo(c.expected), 1)
        }
    }

    @Test
    fun scaleOnly() {
        val uniform = Transform(Point(0, 0), Angle.ZERO, 2.0, 2.0)
        assertTrue(uniform.hasOneScale)
        assertNear(Point(200, 100), uniform.apply(Point(100, 50)), 0)
        assertNear(Point(100, 50), uniform.undo(Point(200, 100)), 0)
        val half = Transform(Point(0, 0), Angle.ZERO, 0.5, 0.5)
        assertNear(Point(50, 25), half.apply(Point(100, 50)), 0)
        val nonuniform = Transform(Point(0, 0), Angle.ZERO, 2.0, 0.5)
        assertFalse(nonuniform.hasOneScale)
        assertNear(Point(200, 50), nonuniform.apply(Point(100, 100)), 0)
        assertNear(Point(100, 100), nonuniform.undo(Point(200, 50)), 0)
    }

    @Test
    fun compoundSrtOracle() {
        val t = Transform(Point(1000, 500), Angle.QUARTER, 2.0, 2.0)
        assertNear(Point(1000, 480), t.apply(Point(10, 0)), 1)
        assertNear(Point(10, 0), t.undo(t.apply(Point(10, 0))), 1)
    }

    @Test
    fun undoRoundTrip() {
        val ts = mutableListOf(
            Transform(Point(100, 200), Angle(37.5), 1.0, 1.0),
            Transform(Point(-50, 75), Angle(123.4), 1.5, 1.5),
            Transform(Point(0, 0), Angle(60.0), 2.0, 0.5),
            Transform(Point(1234, -567), Angle(89.0), 0.75, 1.25),
        )
        val probes = mutableListOf(Point(0, 0), Point(100, 0), Point(0, 100), Point(250, -125), Point(-300, 400))
        for (t in ts) {
            for (p in probes) {
                val round = t.undo(t.apply(p))
                assertNear(p, round, 1)
            }
        }
    }

    @Test
    fun rescaleAroundFixedPointInvariant() {
        val t = Transform(Point(1000, 500), Angle.ZERO, 1.0, 1.0)
        val libPoint = Point(25, 25)
        val fixedPoint = t.apply(libPoint)
        val rescaled = t.rescaledAround(fixedPoint, 3.0, 3.0)
        assertNear(fixedPoint, rescaled.apply(libPoint), 1)
    }

    @Test
    fun rescaleAroundComposesScale() {
        val t = Transform(Point(1000, 500), Angle.ZERO, 1.5, 1.5)
        val rescaled = t.rescaledAround(Point(0, 0), 2.0, 2.0)
        assertClose(3.0, rescaled.scaleX, 1e-6)
        assertClose(3.0, rescaled.scaleY, 1e-6)
    }

    @Test
    fun rescaleAroundAnchorFollowsCenter() {
        val t = Transform(Point(1000, 500), Angle.ZERO, 1.0, 1.0)
        val r = t.rescaledAround(Point(0, 0), 2.0, 2.0)
        assertNear(Point(2000, 1000), r.offset, 0)
    }

    @Test
    fun rescaleAroundRotatedNonUniformScalesLocalAxes() {
        val t = Transform(Point(1000, 500), Angle(90.0), 1.0, 1.0)
        val r = t.rescaledAround(Point(0, 0), 2.0, 3.0)
        assertClose(2.0, r.scaleX, 1e-6)
        assertClose(3.0, r.scaleY, 1e-6)
    }

    @Test
    fun rescaleAroundRotatedFixedPointInvariant() {
        val t = Transform(Point(1000, 500), Angle(90.0), 1.0, 1.0)
        val libPoint = Point(25, 40)
        val fixedPoint = t.apply(libPoint)
        val r = t.rescaledAround(fixedPoint, 2.0, 3.0)
        assertNear(fixedPoint, r.apply(libPoint), 1)
    }

    @Test
    fun equalityAndInequality() {
        val a = Transform(Point(100, 200), Angle.EIGHTH, 1.5, 0.5)
        val b = Transform(Point(100, 200), Angle.EIGHTH, 1.5, 0.5)
        val c = Transform(Point(100, 200), Angle.EIGHTH, 1.5, 0.6)
        assertEquals(b, a)
        assertNotEquals(c, a)
    }

    @Test
    fun applyLinearScaleArithmeticMean() {
        val t = Transform(Point(0, 0), Angle.ZERO, 2.0, 1.0)
        assertClose(150.0, 100.0 * t.lengthScale, 1e-9)
        val uniform = Transform(Point(0, 0), Angle.ZERO, 0.5, 0.5)
        assertClose(50.0, 100.0 * uniform.lengthScale, 1e-9)
    }

    @Test
    fun roundingNoiseKeepsScaleUniform() {
        val noisy = 1.0 + 2.220446049250313E-16
        val t = Transform(Point(0, 0), Angle(2.5), 1.0, noisy)
        assertTrue(t.hasOneScale)
        assertTrue(t.hasUnitScale)
        val scaled = Transform(Point(0, 0), Angle.ZERO, 1.0, 1.0 + 1e-6)
        assertFalse(scaled.hasOneScale)
        assertFalse(scaled.hasUnitScale)
    }

    @Test
    fun inverseApplyRoundTrip() {
        for (t in listOf(
            Transform(Point(100, 200), Angle(37.5), 1.0, 1.0),
            Transform(Point(-50, 75), Angle(123.4), 1.5, 1.5),
            Transform(Point(0, 0), Angle(60.0), 2.0, 0.5),
            Transform(Point(1234, -567), Angle(89.0), 0.75, 1.25),
        )) {
            for (p in listOf(Point(0, 0), Point(100, 0), Point(0, 100), Point(250, -125), Point(-300, 400))) {
                assertNear(p, t.undo(t.apply(p)), 1)
            }
        }
    }
}

private class Case(val angle: Angle, val p: Point, val expected: Point)
