package dittotrace.geometry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LineTest {
    @Test
    fun contains() {
        for (c in containsCases) {
            val contains = c.ray.contains(c.point)
            assertEquals(c.expectedContains, contains)
        }
    }

    @Test
    fun intersect() {
        for (c in intersectCases) {
            val intersection = c.first.crossing(c.second)
            assertEquals((c.expectedIntersection != null), (intersection != null))
            if (intersection != null) {
                assertEquals(c.expectedIntersection, intersection)
            }
        }
    }

    @Test
    fun clipToBox() {
        for (c in clipToBoxCases) {
            val clipped = c.ray.clipped(c.box)
            assertEquals((c.expectedClippedSeg != null), (clipped != null))
            if (clipped != null) {
                assertTrue(haveSameEnds(clipped, assertNotNull(c.expectedClippedSeg)))
            }
        }
    }
}

private class HalfLineBoxClipCase(val name: String, val ray: Ray, val box: Box, val expectedClippedSeg: Segment?)

private class HalfLineHalfLineIntersectionCase(val name: String, val first: Ray, val second: Ray, val expectedIntersection: Point?)

private class HalfLineContainsPointCase(val name: String, val ray: Ray, val point: Point, val expectedContains: Boolean)

private val containsCases = mutableListOf(
    HalfLineContainsPointCase("Point on the ray", Ray(Point(0, 0), Point(100, 100)), Point(50, 50), true),
    HalfLineContainsPointCase("Point on the ray start", Ray(Point(0, 0), Point(100, 100)), Point(0, 0), true),
    HalfLineContainsPointCase("Point on the ray end", Ray(Point(0, 0), Point(100, 100)), Point(100, 100), true),
    HalfLineContainsPointCase("Point on the ray, past the end", Ray(Point(0, 0), Point(100, 100)), Point(150, 150), true),
    HalfLineContainsPointCase(
        "Point on the infinite line, but on the wrong side",
        Ray(Point(0, 0), Point(100, 100)),
        Point(-50, -50),
        false,
    ),
    HalfLineContainsPointCase("Point to one side", Ray(Point(0, 0), Point(100, 100)), Point(50, 0), false),
)

private val intersectCases = mutableListOf(
    HalfLineHalfLineIntersectionCase(
        "Simple cross",
        Ray(Point(-100, -100), Point(0, 0)),
        Ray(Point(100, -100), Point(0, 0)),
        Point(0, 0),
    ),
    HalfLineHalfLineIntersectionCase(
        "Parallel, no intersection",
        Ray(Point(-100, 0), Point(-100, 100)),
        Ray(Point(100, 0), Point(100, 100)),
        null,
    ),
)

private val clipToBoxCases = mutableListOf(
    HalfLineBoxClipCase(
        "Center to right edge",
        Ray(Point(0, 0), Point(100, 0)),
        Box.ofSize(Point(-1000, -1000), 2000, 2000),
        Segment(Point(0, 0), Point(1000, 0)),
    ),
    HalfLineBoxClipCase(
        "Centre to corner",
        Ray(Point(0, 0), Point(100, 100)),
        Box.ofSize(Point(-1000, -1000), 2000, 2000),
        Segment(Point(0, 0), Point(1000, 1000)),
    ),
    HalfLineBoxClipCase("Ray not in the box", Ray(Point(1500, 0), Point(1600, 0)), Box.ofSize(Point(-1000, -1000), 2000, 2000), null),
    HalfLineBoxClipCase(
        "Ray starts outside but crosses box",
        Ray(Point(-1500, 0), Point(0, 0)),
        Box.ofSize(Point(-1000, -1000), 2000, 2000),
        Segment(Point(-1000, 0), Point(1000, 0)),
    ),
)
