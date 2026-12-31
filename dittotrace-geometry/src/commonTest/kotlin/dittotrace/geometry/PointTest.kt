package dittotrace.geometry

import dittotrace.maths.Int128
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PointTest {
    @Test
    fun constexpr() {
        val a = Point(1, 2)
        val b = a + Point(3, 4) - Point(1, 1)
        assertEquals(Point(3, 5), b)
        assertEquals(9 + 25L, b.squaredLength)
        assertTrue(b > a && a < b && a != b)
        assertEquals(4 + 9L, a.squaredDistanceTo(b))
        assertEquals(a, minOf(a, b))
    }

    @Test
    fun testCrossProduct() = assertEquals(1, Point(1, 0).cross(Point(0, 1)))

    @Test
    fun testDotProduct() = assertEquals(0, Point(1, 0).dot(Point(0, 1)))

    @Test
    fun testEuclideanNormExact() {
        // The nearest double to the root rounds up here, to 95556683.
        assertEquals(95556682, Point(175139, 95556522).length)
        assertEquals(Int.MAX_VALUE, Point(Int.MIN_VALUE, 0).length)
        assertEquals(Int.MAX_VALUE, Point(Int.MIN_VALUE, Int.MIN_VALUE).length)
        assertEquals(Long.MAX_VALUE, Point(Int.MIN_VALUE, Int.MIN_VALUE).squaredLength)
    }

    @Test
    fun testResize() {
        assertEquals(Point(6, 5), Point(4, 3).resized(8))
        assertEquals(Point(10, -2), Point(5, -1).resized(10))
        assertEquals(Point(-4, 2), Point(-2, 1).resized(4))
        assertEquals(Point(1, 1), Point(1, 1).resized(1))
        assertEquals(Point(-71, -71), Point(-70, -70).resized(100))
    }

    @Test
    fun testCasting() {
        assertEquals(RealPoint(4.0, 3.0), Point(4, 3).toReal())
        assertEquals(Point(4, 3), RealPoint(4.0, 3.0).rounded())
    }

    @Test
    fun orientationSignBeyondDoublePrecision() {
        val a = Point(-1500000000, -1500000000)
        val b = Point(1500000001, 1500000000)
        val c = Point(1500000002, 1500000001)
        assertEquals(1, orientation(a, b, c))
        assertEquals(-1, orientation(a, c, b))
    }

    @Test
    fun inCircleDelaunayLegalExact() {
        val a = Point(0, 0)
        val b = Point(1000000, 0)
        val c = Point(0, 1000000)
        assertTrue(isDelaunay(a, b, c, Point(1000000, 1000000)))
        assertFalse(isDelaunay(a, b, c, Point(999999, 999999)))
        assertTrue(isDelaunay(a, b, c, Point(1000001, 1000001)))
        assertFalse(isDelaunay(Point(0, 0), Point(1000000000, 0), Point(1000000000, 1), Point(1, 1)))
    }

    @Test
    fun randomAgainstLongDouble() {
        val random = Random(4242)
        fun value() = random.nextLong() shr random.nextInt(64)
        repeat(20000) {
            val (ax, ay, bx, by) = List(4) { value() }
            assertEquals(Int128.ofProduct(ax, by), wideCross(ax, ay, bx, by) + Int128.ofProduct(ay, bx))
        }
    }
}
