package dittotrace.maths

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every bit of every result equals glibc 2.39's own code, run without fused multiply-add, at each tenth of a degree
 * from -360° to 720°. The expected values are hashes of what tools/maths-reference.c prints there.
 */
class AgainstGlibcTest {
    private fun hashOf(value: (step: Int, angle: Double) -> Double): String {
        var hash = 0xcbf29ce484222325uL
        for (step in -3600 until 7200) {
            hash = (hash xor value(step, step * 0.1 * (PI / 180)).toRawBits().toULong()) * 0x100000001b3uL
            hash = hash xor (hash shr 29)
        }
        return hash.toString(16).padStart(16, '0')
    }

    @Test
    fun sines() = assertEquals("7a5d1e441871cba1", hashOf { _, d -> sin(d) })

    @Test
    fun cosines() = assertEquals("4e3ac226556b81b7", hashOf { _, d -> cos(d) })

    @Test
    fun tangents() = assertEquals("43c9c66f59b96f4c", hashOf { _, d -> tan(d) })

    @Test
    fun sinesOfLargeAngles() = assertEquals("ad25f4f7b5c4003a", hashOf { _, d -> sin(d * 1e7) })

    @Test
    fun arctangents() = assertEquals("f16a4ffa2a3a3190", hashOf { _, d -> atan(d) })

    @Test
    fun arcsines() = assertEquals("ef345517abbc425e", hashOf { step, _ -> asin(step / 7200.0) })

    @Test
    fun arccosines() = assertEquals("15d47e2eae6a080e", hashOf { step, _ -> acos(step / 7200.0) })

    @Test
    fun directions() = assertEquals("ec53ed9a30425161", hashOf { step, d -> atan2(step.toDouble(), d * 37 - 100) })

    @Test
    fun hypotenuses() = assertEquals("06338a09ba55732e", hashOf { step, d -> hypot(step.toDouble(), d * 37) })

    @Test
    fun directionsOnAxesFollowC() {
        assertEquals(0.0, atan2(0.0, 1.0))
        assertEquals(-0.0, atan2(-0.0, 1.0))
        assertEquals(PI, atan2(0.0, -0.0))
        assertEquals(-PI, atan2(-0.0, -1.0))
        assertEquals(PI / 2, atan2(1.0, -0.0))
        assertEquals(-PI / 2, atan2(Double.NEGATIVE_INFINITY, 5.0))
        assertEquals(2.356194490192345, atan2(Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY))
        assertEquals(Double.NaN, atan2(Double.NaN, 0.0))
    }
}
