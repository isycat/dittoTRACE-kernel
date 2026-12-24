package dittotrace.geometry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BoxTest {
    @Test
    fun defaultConstructor() {
        val box = Box.EMPTY
        assertTrue(box.isEmpty)
        assertEquals(0L, box.width)
        assertEquals(0L, box.height)
    }

    @Test
    fun basicInt() {
        val box = Box.ofSize(Point(1, 2), 3, 4)
        assertEquals(Point(1, 2), box.origin)
        assertEquals(3L, box.width)
        assertEquals(4L, box.height)
        assertEquals(Box.ofSize(Point(1, 2), 3, 4), box)
        val inflated = box.inflated(1)
        assertEquals(Point(0, 1), inflated.origin)
        assertEquals(5L, inflated.width)
        assertEquals(6L, inflated.height)
        assertEquals(inflated, box.inflated(1, 1))
    }

    @Test
    fun constexpr() {
        val box1234 = Box.ofSize(Point(1, 2), 3, 4)
        val box0156 = box1234.inflated(1)
        assertEquals(Point(0, 1), box0156.origin)
        assertEquals(5L, box0156.width)
        assertEquals(6L, box0156.height)
        assertTrue(box1234.squaredDiagonal < box0156.squaredDiagonal)
        val box121004 = box1234.moved(Point(100, 0)).merged(box1234)
        assertEquals(Point(1, 2), box121004.origin)
        assertEquals(103L, box121004.width)
        assertEquals(4L, box121004.height)
    }

    @Test
    fun byCorners() {
        val boxByCorners = Box.ofCorners(Point(1, 2), Point(3, 4))
        val boxByPosSize = Box.ofSize(Point(1, 2), 2, 2)
        assertEquals(boxByPosSize, boxByCorners)
    }

    @Test
    fun byCentre() {
        val boxByCenter = Box.ofCenter(Point(100, 100), 20, 20)
        val boxByPosSize = Box.ofSize(Point(90, 90), 20, 20)
        assertEquals(boxByPosSize, boxByCenter)
    }

    @Test
    fun testClosestPointTo() {
        val box = Box.ofSize(Point(1, 2), 3, 4)
        assertEquals(Point(1, 2), box.nearestPoint(Point(0, 0)))
        assertEquals(Point(2, 2), box.nearestPoint(Point(2, 0)))
        assertEquals(Point(4, 2), box.nearestPoint(Point(6, 0)))
        assertEquals(Point(4, 5), box.nearestPoint(Point(6, 5)))
        assertEquals(Point(4, 6), box.nearestPoint(Point(6, 7)))
        assertEquals(Point(3, 6), box.nearestPoint(Point(3, 7)))
        assertEquals(Point(1, 6), box.nearestPoint(Point(0, 7)))
        assertEquals(Point(1, 3), box.nearestPoint(Point(0, 3)))
        assertEquals(Point(2, 4), box.nearestPoint(Point(2, 4)))
    }

    @Test
    fun testFarthestPointTo() {
        val box = Box.ofSize(Point(10, 20), 30, 40)
        assertEquals(Point(40, 60), box.farthestPoint(Point(0, 0)))
        assertEquals(Point(10, 60), box.farthestPoint(Point(60, 0)))
        assertEquals(Point(10, 20), box.farthestPoint(Point(60, 70)))
        assertEquals(Point(40, 20), box.farthestPoint(Point(0, 70)))
        assertEquals(Point(40, 60), box.farthestPoint(Point(20, 30)))
        assertEquals(Point(10, 60), box.farthestPoint(Point(30, 30)))
        assertEquals(Point(10, 20), box.farthestPoint(Point(30, 50)))
        assertEquals(Point(40, 20), box.farthestPoint(Point(20, 50)))
    }

    @Test
    fun testIntersectsCircle() {
        val box = Box.ofSize(Point(1, 2), 6, 8)
        assertTrue(box.intersectsCircle(Point(4, 6), 5))
        assertTrue(box.intersectsCircle(Point(4, 6), 6))
        assertTrue(box.intersectsCircle(Point(4, 6), 2))
        assertFalse(box.intersectsCircle(Point(14, 6), 5))
    }

    @Test
    fun testIntersectsCircleEdge() {
        val box = Box.ofSize(Point(1, 2), 6, 8)
        assertTrue(box.intersectsCircleEdge(Point(4, 6), 5, 1))
        assertFalse(box.intersectsCircleEdge(Point(4, 6), 6, 1))
        assertTrue(box.intersectsCircleEdge(Point(4, 6), 2, 1))
        assertFalse(box.intersectsCircleEdge(Point(14, 6), 5, 1))
    }

    @Test
    fun squaredDistanceToPoint() {
        val box = Box.ofSize(Point(0, 0), 100, 100)
        assertEquals(810000L, box.squaredDistanceTo(Point(1000, 50)))
        assertEquals(400L, box.squaredDistanceTo(Point(-20, 50)))
        assertEquals(810000L, box.squaredDistanceTo(Point(50, 1000)))
        assertEquals(900L, box.squaredDistanceTo(Point(50, -30)))
        assertEquals(0L, box.squaredDistanceTo(Point(50, 50)))
        val coords = listOf(-300, -100, -1, 0, 1, 50, 99, 100, 101, 250, 1000)
        for (b in listOf(
            box,
            Box.ofSize(Point(10, -40), 60, 25),
            Box.ofSize(Point(100, 100), -100, -100),
        )) {
            for (x in coords) {
                for (y in coords) {
                    assertEquals(refSquaredDistance(b, Point(x, y)), b.squaredDistanceTo(Point(x, y)))
                }
            }
        }
    }

    @Test
    fun inflateSentinelDoesNotWrap() {
        val delta = Int.MAX_VALUE / 2 + 50000
        val box = Box.ofSize(Point(1000, 2000), 300, 400).inflated(delta)
        assertEquals(1000 - delta, box.left)
        assertEquals(2000 - delta, box.top)
        assertEquals(300L + 2 * delta.toLong(), box.width)
        assertEquals(400 + 2 * delta.toLong(), box.height)
        val huge = Box.ofSize(Point(-1000, 500), 2000, 100).inflated(Int.MAX_VALUE)
        assertEquals(Int.MIN_VALUE, huge.left)
        assertTrue(huge.top <= 500)
        assertTrue(huge.left.toLong() + huge.width >= 1000)
        assertTrue(huge.top.toLong() + huge.height >= 600)
    }
}

private fun refSquaredDistance(box: Box, p: Point): Long {
    val dx = if (p.x < box.left) box.left.toLong() - p.x else maxOf(p.x.toLong() - box.right, 0L)
    val dy = if (p.y < box.top) box.top.toLong() - p.y else maxOf(p.y.toLong() - box.bottom, 0L)
    return dx * dx + dy * dy
}
