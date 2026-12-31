package dittotrace.geometry

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RowIndexTest {
    @Test
    fun correctnessAllStrategiesAgree() {
        val size = 1000000
        val margin = 1000
        val square = makeSquare(size)
        val ystripes = RowIndex(square)
        val sampleArea = Box.ofSize(Point(-size / 2, -size / 2), 2L * size, 2L * size)
        var tested = 0
        var inside = 0
        fun nearEdge(v: Int, lo: Int, hi: Int) = abs(v - lo) <= margin || abs(v - hi) <= margin
        for (pt in generateRandomPoints(sampleArea, 10000, 42)) {
            if (nearEdge(pt.x, 0, size) || nearEdge(pt.y, 0, size)) {
                continue
            }
            val expected = pt.x > 0 && pt.x < size && pt.y > 0 && pt.y < size
            tested++
            inside += if (expected) 1 else 0
            assertEquals(expected, square.contains(pt))
            assertEquals(expected, ystripes.contains(pt, 0))
        }
        assertTrue(tested > 5000)
        assertTrue(inside > 0)
        assertTrue(inside < tested)
    }

    @Test
    fun correctnessEdgeCases() {
        val square = makeSquare(1000000)
        val ystripes = RowIndex(square)
        val cases = mutableListOf(
            TestPoint(Point(500000, 500000), true, "center"),
            TestPoint(Point(100000, 100000), true, "inside near corner"),
            TestPoint(Point(900000, 900000), true, "inside far corner"),
            TestPoint(Point(-100000, 500000), false, "outside left"),
            TestPoint(Point(500000, -100000), false, "outside above"),
            TestPoint(Point(1500000, 500000), false, "outside right"),
            TestPoint(Point(500000, 1500000), false, "outside below"),
            TestPoint(Point(500000, -1000000), false, "outside Y range above"),
            TestPoint(Point(500000, 3000000), false, "outside Y range below"),
        )
        for (tc in cases) {
            assertEquals(tc.expectedInside, square.contains(tc.pt))
            assertEquals(tc.expectedInside, ystripes.contains(tc.pt, 0))
        }
    }

    @Test
    fun correctnessPolygonWithHoles() {
        val poly = polygonsOf(squareAt(0, 0, 1000))
        poly.addHole(squareAt(400, 400, 200))
        val ystripes = RowIndex(poly)
        val cases = mutableListOf(
            Pair(Point(100, 100), true),
            Pair(Point(500, 500), false),
            Pair(Point(1500, 500), false),
            Pair(Point(800, 200), true),
        )
        for ((pt, expected) in cases) {
            assertEquals(expected, ystripes.contains(pt, 0))
            assertEquals(expected, poly.contains(pt))
        }
        assertFalse(ystripes.contains(Point(410, 500), 20))
        assertTrue(ystripes.contains(Point(-10, 500), 20))
        val bbox = poly.box
        var mismatches = 0
        for (pt in generateRandomPoints(bbox, 10000, 42)) {
            if (ystripes.contains(pt, 0) != poly.contains(pt)) {
                mismatches++
            }
        }
        assertEquals(0, mismatches)
    }

    @Test
    fun shapesMeetTheAreaAsTheyCollideWithIt() {
        val ring = polygonsOf(squareAt(0, 0, 1000)).also { it.addHole(squareAt(300, 300, 400)) }
        ring.add(polygonsOf(squareAt(1500, 200, 100)))
        val index = RowIndex(ring)
        val places = generateRandomPoints(Box(-200, -200, 1800, 1200), 600, 7)
        var met = 0
        for ((i, a) in places.withIndex()) {
            val b = a + Point(i % 97 - 48, i % 53 - 26) * (i % 9)
            val shapes = listOf<Shape>(
                ThickSegment(a, b, i % 41),
                Rectangle(a, Point(1 + i % 301, 1 + i % 173)),
                polygonsOf(squareAt(a.x, a.y, 50 + i % 401)),
            )
            for (shape in shapes) {
                assertEquals(ring.collides(shape), index.meets(shape), "$shape")
                if (index.meets(shape)) met++
            }
            assertEquals(ring.collides(a, 0, null), index.covers(a))
        }
        assertTrue(met in 600..1800)
        assertTrue(index.covers(Point(1000, 500)) && index.covers(Point(300, 400)) && !index.covers(Point(500, 500)))
    }
}

private class TestPoint(val pt: Point, val expectedInside: Boolean, val description: String)

private fun makeSquare(size: Int) = polygonsOf(squareAt(0, 0, size))

private fun generateRandomPoints(box: Box, count: Int, seed: Int): List<Point> {
    val random = Random(seed)
    return List(count) { Point(random.nextInt(box.left, box.right + 1), random.nextInt(box.top, box.bottom + 1)) }
}
