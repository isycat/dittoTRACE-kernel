package dittotrace.geometry

import kotlin.math.abs
import kotlin.math.nextDown
import kotlin.math.nextUp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AngleTest {
    @Test
    fun normalize() {
        for (c in normalizeCases) {
            val normalized = Angle(c.angle).normalized()
            val normalizedNegative = Angle(c.angle).normalizedNegative()
            val normalized90 = Angle(c.angle).normalized90()
            val normalized180 = Angle(c.angle).normalized180()
            val normalized720 = Angle(c.angle).normalized720()
            assertEquals(c.expNormalized, normalized.degrees)
            assertEquals(c.expNormalizedNegative, normalizedNegative.degrees)
            assertEquals(c.expNormalized90, normalized90.degrees)
            assertEquals(c.expNormalized180, normalized180.degrees)
            assertEquals(c.expNormalized720, normalized720.degrees)
        }
    }

    @Test
    fun normalizeHugeAndNonFinite() {
        assertEquals(0.0, Angle(Double.NaN).normalized180().degrees)
        val cases = listOf(
            EdaAngleNormaliseCase(1e19, 280.0, -80.0, -80.0, -80.0, 280.0),
            EdaAngleNormaliseCase(-1e19, 80.0, -280.0, 80.0, 80.0, -280.0),
            EdaAngleNormaliseCase(Double.POSITIVE_INFINITY, 0.0, 0.0, 0.0, 0.0, 0.0),
            EdaAngleNormaliseCase(-Double.POSITIVE_INFINITY, 0.0, 0.0, 0.0, 0.0, 0.0),
            EdaAngleNormaliseCase(Double.NaN, 0.0, 0.0, 0.0, 0.0, 0.0),
        )
        for (c in cases) {
            assertEquals(c.expNormalized, Angle(c.angle).normalized().degrees)
            assertEquals(c.expNormalizedNegative, Angle(c.angle).normalizedNegative().degrees)
            assertEquals(c.expNormalized90, Angle(c.angle).normalized90().degrees)
            assertEquals(c.expNormalized180, Angle(c.angle).normalized180().degrees)
            assertEquals(c.expNormalized720, Angle(c.angle).normalized720().degrees)
        }
        assertTrue(Angle(9e18).isCardinal)
        assertFalse(Angle(9e18).isCardinalVertical)
        for (bad in listOf(Double.POSITIVE_INFINITY, -Double.POSITIVE_INFINITY)) {
            assertFalse(Angle(bad).isCardinal)
            assertFalse(Angle(bad).isCardinalVertical)
        }
    }

    @Test
    fun normalizeMatchesSteppingLoops() {
        val inputs = mutableListOf<Double>()
        for (i in -40..40) {
            val base = 45.0 * i
            inputs.addAll(listOf(base, base.nextDown(), base.nextUp(), base - 1e-20, base + 1e-20))
        }
        for (i in -5000..5000) {
            inputs.add(i * 199.87654321)
        }
        inputs.addAll(listOf(0.0, -0.0, 1e-300, -1e-300))
        fun sameBits(a: Double, b: Double) = a == b && (1 / a < 0) == (1 / b < 0)
        for (x in inputs) {
            assertTrue(sameBits(Angle(x).normalized().degrees, refStep(x, RefRange(0.0, true, 360.0, false), 360.0)))
            assertTrue(sameBits(Angle(x).normalizedNegative().degrees, refStep(x, RefRange(-360.0, false, 0.0, true), 360.0)))
            assertTrue(sameBits(Angle(x).normalized90().degrees, refStep(x, RefRange(-90.0, true, 90.0, true), 180.0)))
            assertTrue(sameBits(Angle(x).normalized180().degrees, refStep(x, RefRange(-180.0, false, 180.0, true), 360.0)))
            assertTrue(sameBits(Angle(x).normalized720().degrees, refStep(x, RefRange(-360.0, true, 360.0, false), 360.0)))
            assertEquals(refIsCardinal(x), Angle(x).isCardinal)
            assertEquals(refIsCardinal90(x), Angle(x).isCardinalVertical)
        }
    }

    @Test
    fun constantAngles() {
        assertEquals(0.0, Angle.ZERO.degrees)
        assertEquals(45.0, Angle.EIGHTH.degrees)
        assertEquals(90.0, Angle.QUARTER.degrees)
        assertEquals(135.0, (Angle.EIGHTH * 3.0).degrees)
        assertEquals(180.0, Angle.HALF.degrees)
        assertEquals(270.0, Angle.THREE_QUARTER.degrees)
        assertEquals(360.0, Angle.FULL.degrees)
        assertEquals(0.0, Angle.ZERO.degrees)
        assertEquals(90.0, Angle.QUARTER.degrees)
        assertEquals(360.0, Angle.FULL.degrees)
    }

    @Test
    fun snapped() {
        assertEquals(90.0, deg(80).snapped(Angle.QUARTER).degrees)
        assertEquals(0.0, deg(30).snapped(Angle.QUARTER).degrees)
        assertEquals(180.0, deg(135).snapped(Angle.QUARTER).degrees)
        assertEquals(90.0, deg(45).snapped(Angle.QUARTER).degrees)
        assertEquals(0.0, deg(-10).snapped(Angle.QUARTER).degrees)
        assertEquals(90.0, deg(80).snapped(Angle.EIGHTH).degrees)
        assertEquals(5.0, deg(5).snapped(Angle.ZERO).degrees)
        fun residual(raw: Int, period: Angle): Double {
            val a = deg(raw)
            return (a - a.snapped(period)).degrees
        }
        assertEquals(-10.0, residual(80, Angle.QUARTER))
        assertEquals(30.0, residual(30, Angle.QUARTER))
        assertEquals(-45.0, residual(135, Angle.QUARTER))
        assertEquals(0.0, residual(0, Angle.QUARTER))
    }

    @Test
    fun angleReflect() {
        fun checkReflect(degrees: Int, axisDegrees: Int, expected: Double) {
            val angle = deg(degrees)
            val axis = deg(axisDegrees)
            val reflected = angle.reflected(axis)
            assertEquals(expected, reflected.normalized().degrees)
            val reversed = reflected.reflected(axis)
            assertEquals(angle.normalized().degrees, reversed.normalized().degrees)
            val reversedAxis = axis + deg(180)
            val reflectedWithReversedAxis = angle.reflected(reversedAxis)
            assertEquals(expected, reflectedWithReversedAxis.normalized().degrees)
        }
        checkReflect(90, 0, 270.0)
        checkReflect(45, 90, 135.0)
        checkReflect(-90, 45, 180.0)
        checkReflect(45, 45, 45.0)
    }

    @Test
    fun orientation() {
        assertEquals(10.0, orientation(370).angle.degrees)
        assertEquals(270.0, orientation(-90).angle.degrees)
        assertEquals(orientation(10), orientation(370))
        val turn = orientation(350)
        assertEquals(20.0, (turn + deg(30)).angle.degrees)
        assertEquals(20.0, (turn + deg(30)).angle.degrees)
        assertEquals(20.0, (turn + deg(30)).angle.degrees)
        assertEquals(350.0, (turn + deg(30) - deg(30)).angle.degrees)
        assertEquals(315.0, (-orientation(45)).angle.degrees)
        assertEquals(270.0, (-orientation(270) + Angle.HALF).angle.degrees)
        assertEquals(20.0, (orientation(10) - deg(350)).angle.degrees)
        val diff = orientation(10) - orientation(350)
        assertEquals(-340.0, diff.degrees)
        assertFalse((1 / (-orientation(0)).angle.degrees < 0))
    }

    @Test
    fun orientationReflect() {
        assertEquals(150.0, orientation(30).reflected(deg(90)).angle.degrees)
        assertEquals(90.0, orientation(0).reflected(deg(45)).angle.degrees)
    }
}

private class EdaAngleNormaliseCase(
    val angle: Double,
    val expNormalized: Double,
    val expNormalizedNegative: Double,
    val expNormalized90: Double,
    val expNormalized180: Double,
    val expNormalized720: Double,
)

private val normalizeCases = listOf(
    EdaAngleNormaliseCase(90.0, 90.0, -270.0, 90.0, 90.0, 90.0),
    EdaAngleNormaliseCase(-90.0, 270.0, -90.0, -90.0, -90.0, -90.0),
    EdaAngleNormaliseCase(135.0, 135.0, -225.0, -45.0, 135.0, 135.0),
    EdaAngleNormaliseCase(-135.0, 225.0, -135.0, 45.0, -135.0, -135.0),
    EdaAngleNormaliseCase(180.0, 180.0, -180.0, 0.0, 180.0, 180.0),
    EdaAngleNormaliseCase(-180.0, 180.0, -180.0, 0.0, 180.0, -180.0),
    EdaAngleNormaliseCase(360.0, 0.0, 0.0, 0.0, 0.0, 0.0),
    EdaAngleNormaliseCase(-360.0, 0.0, 0.0, 0.0, 0.0, -360.0),
    EdaAngleNormaliseCase(390.0, 30.0, -330.0, 30.0, 30.0, 30.0),
    EdaAngleNormaliseCase(-390.0, 330.0, -30.0, -30.0, -30.0, -30.0),
    EdaAngleNormaliseCase(720.0, 0.0, 0.0, 0.0, 0.0, 0.0),
    EdaAngleNormaliseCase(-720.0, 0.0, 0.0, 0.0, 0.0, -360.0),
)

private class RefRange(val low: Double, val lowIncl: Boolean, val high: Double, val highIncl: Boolean)

private fun refStep(value: Double, range: RefRange, period: Double): Double {
    var value = value
    while (if (range.lowIncl) value < range.low else value <= range.low) {
        value += period
    }
    while (if (range.highIncl) value > range.high else value >= range.high) {
        value -= period
    }
    return value
}

private fun refIsCardinal(value: Double): Boolean {
    var value = value
    while (value < 0.0) {
        value += 90.0
    }
    while (value >= 90.0) {
        value -= 90.0
    }
    return value == 0.0
}

private fun refIsCardinal90(value: Double): Boolean {
    var value = value
    value = abs(value)
    while (value >= 180.0) {
        value -= 180.0
    }
    return value == 90.0
}

private fun deg(d: Number): Angle = Angle(d.toDouble())

private fun orientation(d: Number): Orientation = Orientation.of(deg(d))
