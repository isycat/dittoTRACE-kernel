package dittotrace.geometry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OrthogonalHullTest {
    /** Boxes across a corner from each other and boxes that hardly touch share no wide column or row. */
    @Test
    fun disjointBoxesStayOneSimpleOutline() {
        check(2, 300.0, square(0, 0, 10), square(20, 20, 10))
        check(2, 300.0, square(0, 20, 10), square(20, 0, 10))
        check(2, 300.0, square(0, 0, 10), square(10, 20, 10))
        check(2, 300.0, square(0, 0, 10), square(20, 10, 10))
        check(1, 300.0, square(0, 0, 10), square(10, 9, 10))
        check(2, 3e11, square(0, -1_200_000_000, 100), square(0, 1_200_000_000, 100))
    }

    private fun check(bridge: Int, mostArea: Double, vararg boxes: Box) {
        val hull = polygonsOf(orthogonalHull(boxes.toList(), bridge))
        assertFalse(hull.crossesItself())
        assertTrue(hull.area < mostArea)
        for (box in boxes) {
            val uncovered = polygonsOf(Rectangle(box).outline())
            uncovered.subtract(hull)
            assertTrue(uncovered.isEmpty())
        }
        hull.simplify()
        assertEquals(1, hull.outlineCount)
    }

    private fun square(x: Int, y: Int, size: Long) = Box.ofSize(Point(x, y), size, size)
}
