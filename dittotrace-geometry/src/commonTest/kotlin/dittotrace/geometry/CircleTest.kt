package dittotrace.geometry

import dittotrace.maths.rounded
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CircleTest {
    @Test
    fun parameterCtorMod() {
        val circle = Circle(Point(10, 20), 10)
        assertEquals(Point(10, 20), circle.center)
        assertEquals(10, circle.radius)
    }

    @Test
    fun contains() {
        for (c in containsCases) {
            val ret = c.circle.contains(c.point)
            assertEquals(c.expResult, ret)
        }
    }

    @Test
    fun nearestPoint() {
        for (c in nearestPointCases) {
            val ret = c.circle.nearestPoint(c.point)
            assertEquals(c.expResult, ret)
        }
    }

    @Test
    fun intersectCircle() {
        for (c in intersectCircleCases) {
            checkSame(c.expResult, c.circle1.crossings(c.circle2))
            checkSame(c.expResult, c.circle2.crossings(c.circle1))
        }
    }

    @Test
    fun intersect() {
        for (c in intersectSegCases) {
            checkSame(c.expResult, c.circle.crossings(c.seg))
        }
    }

    @Test
    fun intersectLine() {
        for (c in intersectLineCases) {
            checkSame(c.expResult, c.circle.lineCrossings(c.seg))
        }
    }

    @Test
    fun constructFromTanTanPt() {
        for (c in constructTanTanPtCases) {
            val circle = assertNotNull(Circle.touching(c.segA, c.segB, c.pt), c.caseName)
            assertNear(c.expResult.center, circle.center, Circle.ON_LINE)
            assertTrue(abs(c.expResult.radius - circle.radius) <= Circle.ON_LINE, c.caseName)
        }
    }

/** The same points in any order, each to within a few units. */
    private fun checkSame(expected: List<Point>, found: PointList) {
        assertEquals(expected.size, found.size)
        for (p in expected) {
            assertTrue(
                found.toList().any {
                    abs(it.x - p.x) <= Circle.ON_LINE && abs(it.y - p.y) <= Circle.ON_LINE
                },
                "$p is not in $found",
            )
        }
    }
}

private val ON_LINE_ALONG = (Circle.ON_LINE * 0.7071).rounded()
private class ContainsCase(val caseName: String, val circle: Circle, val point: Point, val expResult: Boolean)

private val containsCases = mutableListOf(
    ContainsCase("on center", Circle(Point(100, 100), 200), Point(100, 100), false),
    ContainsCase("0 deg", Circle(Point(100, 100), 200), Point(300, 100), true),
    ContainsCase("0 deg, allowed tolerance pos", Circle(Point(100, 100), 200), Point(100, 300 + Circle.ON_LINE), true),
    ContainsCase("0 deg, allowed tolerance neg", Circle(Point(100, 100), 200), Point(100, 300 - Circle.ON_LINE), true),
    ContainsCase("0 deg, allowed tolerance pos + 1", Circle(Point(100, 100), 200), Point(100, 300 + Circle.ON_LINE + 1), false),
    ContainsCase("0 deg, allowed tolerance neg - 1", Circle(Point(100, 100), 200), Point(100, 300 - Circle.ON_LINE - 1), false),
    ContainsCase("45 deg", Circle(Point(100, 100), 200), Point(241, 241), true),
    ContainsCase("45 deg, allowed tolerance pos", Circle(Point(100, 100), 200), Point(241 + ON_LINE_ALONG, 241 + ON_LINE_ALONG), true),
    ContainsCase(
        "45 deg, allowed tolerance pos + 1",
        Circle(Point(100, 100), 200),
        Point(241 + ON_LINE_ALONG + 1, 241 + ON_LINE_ALONG + 1),
        false,
    ),
    ContainsCase("90 deg", Circle(Point(100, 100), 200), Point(100, 300), true),
    ContainsCase("180 deg", Circle(Point(100, 100), 200), Point(-100, 100), true),
    ContainsCase("270 deg", Circle(Point(100, 100), 200), Point(100, -100), true),
)

private class NearestCase(val caseName: String, val circle: Circle, val point: Point, val expResult: Point)

private val nearestPointCases = mutableListOf(
    NearestCase("on center", Circle(Point(10, 10), 20), Point(10, 10), Point(30, 10)),
    NearestCase("inside", Circle(Point(10, 10), 20), Point(10, 20), Point(10, 30)),
    NearestCase("outside", Circle(Point(10, 10), 20), Point(10, 50), Point(10, 30)),
    NearestCase("angled", Circle(Point(10, 10), 20), Point(50, 50), Point(24, 24)),
)

private class CircleCircleCase(val caseName: String, val circle1: Circle, val circle2: Circle, val expResult: MutableList<Point>)

private val intersectCircleCases = mutableListOf(
    CircleCircleCase(
        "two point aligned",
        Circle(Point(10, 10), 20),
        Circle(Point(10, 45), 20),
        mutableListOf(Point(0, 27), Point(21, 27)),
    ),
    CircleCircleCase("two point angled", Circle(Point(10, 10), 20), Circle(Point(20, 20), 20), mutableListOf(Point(2, 28), Point(28, 2))),
    CircleCircleCase("tangent aligned, external", Circle(Point(10, 10), 20), Circle(Point(10, 50), 20), mutableListOf(Point(10, 30))),
    CircleCircleCase("tangent aligned, internal", Circle(Point(10, 10), 40), Circle(Point(10, 30), 20), mutableListOf(Point(10, 50))),
    CircleCircleCase("no intersection", Circle(Point(10, 10), 20), Circle(Point(10, 51), 20), mutableListOf<Point>()),
    CircleCircleCase(
        "KiROUND overflow 1",
        Circle(Point(44798001, -94001999), 200001),
        Circle(Point(44797999, -94001999), 650001),
        mutableListOf<Point>(),
    ),
    CircleCircleCase(
        "KiROUND overflow 2",
        Circle(Point(50747999, -92402001), 650001),
        Circle(Point(50748001, -92402001), 200001),
        mutableListOf<Point>(),
    ),
    CircleCircleCase(
        "KiROUND overflow 3",
        Circle(Point(43947999, -92402001), 650001),
        Circle(Point(43948001, -92402001), 200001),
        mutableListOf<Point>(),
    ),
    CircleCircleCase(
        "KiROUND overflow 4",
        Circle(Point(46497999, -94001999), 200001),
        Circle(Point(46498001, -94001999), 650001),
        mutableListOf<Point>(),
    ),
    CircleCircleCase(
        "Co-centered, same radius",
        Circle(Point(205999999, 136367974), 3742026),
        Circle(Point(205999999, 136367974), 3742026),
        mutableListOf<Point>(),
    ),
)

private class CircleSegmentCase(val caseName: String, val circle: Circle, val seg: Segment, val expResult: MutableList<Point>)

private val intersectSegCases = mutableListOf(
    CircleSegmentCase(
        "two point aligned",
        Circle(Point(0, 0), 20),
        Segment(Point(10, -40), Point(10, 40)),
        mutableListOf(Point(10, -17), Point(10, 17)),
    ),
    CircleSegmentCase(
        "two point angled",
        Circle(Point(0, 0), 20),
        Segment(Point(-20, -40), Point(20, 40)),
        mutableListOf(Point(8, 17), Point(-8, -17)),
    ),
    CircleSegmentCase("tangent", Circle(Point(0, 0), 20), Segment(Point(20, 0), Point(20, 40)), mutableListOf(Point(20, 0))),
    CircleSegmentCase("no intersection", Circle(Point(0, 0), 20), Segment(Point(25, 0), Point(25, 40)), mutableListOf<Point>()),
    CircleSegmentCase(
        "no intersection: seg end points inside circle",
        Circle(Point(0, 0), 20),
        Segment(Point(0, 10), Point(0, -10)),
        mutableListOf<Point>(),
    ),
)

private val intersectLineCases = mutableListOf(
    CircleSegmentCase(
        "two point aligned",
        Circle(Point(0, 0), 20),
        Segment(Point(10, 45), Point(10, 40)),
        mutableListOf(Point(10, -17), Point(10, 17)),
    ),
    CircleSegmentCase(
        "two point angled",
        Circle(Point(0, 0), 20),
        Segment(Point(-20, -40), Point(20, 40)),
        mutableListOf(Point(8, 17), Point(-8, -17)),
    ),
    CircleSegmentCase("tangent", Circle(Point(0, 0), 20), Segment(Point(20, 0), Point(20, 40)), mutableListOf(Point(20, 0))),
    CircleSegmentCase("no intersection", Circle(Point(0, 0), 20), Segment(Point(25, 0), Point(25, 40)), mutableListOf<Point>()),
    CircleSegmentCase(
        "intersection, seg end points inside circle",
        Circle(Point(0, 0), 20),
        Segment(Point(0, 10), Point(0, -10)),
        mutableListOf(Point(0, 20), Point(0, -20)),
    ),
)

private class TouchingCase(val caseName: String, val segA: Segment, val segB: Segment, val pt: Point, val expResult: Circle)

private val constructTanTanPtCases = mutableListOf(
    TouchingCase(
        "90 degree segs, point on seg",
        Segment(Point(0, 0), Point(0, 1000)),
        Segment(Point(0, 0), Point(1000, 0)),
        Point(0, 400),
        Circle(Point(400, 400), 400),
    ),
    TouchingCase(
        "90 degree segs, point floating",
        Segment(Point(0, 0), Point(0, 1000)),
        Segment(Point(0, 0), Point(1000, 0)),
        Point(200, 100),
        Circle(Point(500, 500), 500),
    ),
    TouchingCase(
        "45 degree segs, point on seg",
        Segment(Point(0, 0), Point(1000, 0)),
        Segment(Point(0, 0), Point(1000, 1000)),
        Point(400, 0),
        Circle(Point(400, 166), 166),
    ),
    TouchingCase(
        "45 degree segs, point floating",
        Segment(Point(0, 0), Point(1000000, 0)),
        Segment(Point(0, 0), Point(1000000, 1000000)),
        Point(200000, 100000),
        Circle(Point(332439, 137701), 137701),
    ),
    TouchingCase(
        "135 degree segs, point on seg",
        Segment(Point(0, 0), Point(1000000, 0)),
        Segment(Point(0, 0), Point(-1000000, 1000000)),
        Point(400000, 0),
        Circle(Point(400009, 965709), 965709),
    ),
    TouchingCase(
        "135 degree segs, point floating",
        Segment(Point(0, 0), Point(1000, 0)),
        Segment(Point(0, 0), Point(-1000, 1000)),
        Point(200, 100),
        Circle(Point(814, 1964), 1964),
    ),
    TouchingCase(
        "point on intersection",
        Segment(Point(10, 0), Point(1000, 0)),
        Segment(Point(10, 0), Point(-1000, 1000)),
        Point(10, 0),
        Circle(Point(10, 0), 0),
    ),
)
