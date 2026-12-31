package dittotrace.geometry

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

class PolygonDistanceTest {
    private fun assertDistance(set: PolygonSet, x: Int, y: Int, length: Int, width: Int, expected: Int) {
        val segment = Segment(x, y, x + length, y)
        val distance = (sqrt(set.squaredDistanceTo(segment).toDouble()) - width / 2).toInt()
        assertTrue(abs(distance - expected) <= 1, "$segment is $distance away")
    }

    @Test
    fun segDistance() {
        val square = polygonsOf(squareAt(-5_000, -5_000, 10_000))
        val squares = polygonsOf(squareAt(-5_000, -5_000, 10_000), squareAt(15_000, -5_000, 10_000))
        assertDistance(square, 0, 15_000, length = 10_000, width = 0, expected = 10_000)
        assertDistance(square, 0, 15_000, length = 10_000, width = 2_000, expected = 9_000)
        assertDistance(squares, 15_000, 15_000, length = 10_000, width = 2_000, expected = 9_000)
        assertDistance(square, -5_000, 0, length = 10_000, width = 0, expected = 0)
        assertDistance(square, -5_000, 0, length = 20_000, width = 0, expected = 0)
        assertDistance(square, -10_000, 0, length = 5_000, width = 0, expected = 0)
        assertDistance(square, -20_000, 0, length = 10_000, width = 2_000, expected = 4_000)
    }
}
