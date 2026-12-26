package dittotrace.geometry

import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RoundedRectangleTest {
    private val corner = Point(1000, 2000)

    @Test
    fun circleFromSquare() = checkFits(10_000_000, 10_000_000, 5_000_000)

    @Test
    fun ovalWide() = checkFits(20_000_000, 10_000_000, 5_000_000)

    @Test
    fun ovalTall() = checkFits(10_000_000, 20_000_000, 5_000_000)

    @Test
    fun normalRoundrect() = checkFits(20_000_000, 10_000_000, 2_000_000)

    @Test
    fun plainRectangle() = checkFits(20_000_000, 10_000_000, 0)

    @Test
    fun plainRectangleCornerOrder() {
        val size = Point(20_000_000, 10_000_000)
        for (rectangle in listOf(Rectangle(corner, size), Rectangle(corner + size, -size))) {
            val outline = rectangle.normalized().outline(MAX_ERROR)
            val expected = listOf(corner, corner + Point(size.x, 0), corner + size, corner + Point(0, size.y))
            assertEquals(expected, outline.points.toList())
        }
    }

    @Test
    fun outlinesFromOutsideCanKeepTheirSize() {
        fun area(side: ErrorSide) = PolygonSet()
            .also { it.addRoundedRectangle(Point.ZERO, Point(2_000_000, 2_000_000), 500_000, 5_000, side) }.area
        val exact = 4e12 - (4 - PI) * 25e10
        assertTrue(area(ErrorSide.OUTSIDE) > exact)
        assertTrue(area(ErrorSide.OUTSIDE_IN_SIZE) < exact)
    }

    private fun checkFits(width: Int, height: Int, radius: Int) {
        val box = Rectangle(corner, Point(width, height), radius).outline(MAX_ERROR).box
        assertNear(corner, box.origin, MAX_ERROR)
        assertTrue(abs(box.width - width) <= MAX_ERROR && abs(box.height - height) <= MAX_ERROR)
    }

    private companion object {
        const val MAX_ERROR = 100
    }
}
