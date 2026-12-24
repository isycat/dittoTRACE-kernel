package dittotrace.geometry

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScatteredPointsTest {
    @Test
    fun degenerateInputs() {
        assertTrue(scatteredPoints(0.0, 1).isEmpty())
        assertTrue(scatteredPoints(-0.1, 1).isEmpty())
        assertTrue(scatteredPoints(0.6, 1).isEmpty())
    }

    @Test
    fun samplesInUnitSquare() {
        for (pt in scatteredPoints(0.125, 42)) {
            assertTrue(pt.x >= 0.0 && pt.x < 1.0)
            assertTrue(pt.y >= 0.0 && pt.y < 1.0)
        }
    }

    @Test
    fun toroidalMinDistanceRespected() {
        val minDist = 0.125
        val samples = scatteredPoints(minDist, 42)
        for (i in 0 until samples.size) {
            for (j in i + 1 until samples.size) {
                assertTrue(torDistSq(samples[i], samples[j]) >= minDist * minDist, "samples " + i + " and " + j + " closer than minDist")
            }
        }
    }

    @Test
    fun deterministicForSeed() {
        val a = scatteredPoints(0.125, 42)
        val b = scatteredPoints(0.125, 42)
        assertEquals(b.size, a.size)
        for (i in 0 until a.size) {
            assertEquals(b[i].x, a[i].x)
            assertEquals(b[i].y, a[i].y)
        }
        val c = scatteredPoints(0.125, 43)
        var differs = (a.size != c.size)
        var i = 0
        while (!differs && i < a.size) {
            differs = (a[i] != c[i])
            ++i
        }
        assertTrue(differs)
    }

    @Test
    fun reasonableDensity() {
        val minDist = 0.125
        val samples = scatteredPoints(minDist, 42)
        assertTrue(samples.size >= 20)
        assertTrue(samples.size <= 74)
    }
}

private fun torDistSq(a: RealPoint, b: RealPoint): Double {
    var dx = abs(a.x - b.x)
    var dy = abs(a.y - b.y)
    if (dx > 0.5) {
        dx = 1.0 - dx
    }
    if (dy > 0.5) {
        dy = 1.0 - dy
    }
    return dx * dx + dy * dy
}
