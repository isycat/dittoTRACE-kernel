package dittotrace.geometry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PolylineCollisionTest {
    @Test
    fun collideRealContourParity() {
        val cases = mutableListOf(
            CorpusCase("One-Air-Max.kicad_polys", 18, 0, 3),
            CorpusCase("issue5093.kicad_polys", 3, 0, 1),
            CorpusCase("bad_triangulation_case.kicad_polys", 47, 0, 3),
        )
        for (test in cases) {
            val poly = kicadZone(test.file, test.zone)
            assertTrue(poly.outlineCount > maxOf(test.outlineA, test.outlineB))
            val a = poly.outline(test.outlineA)
            val b = poly.outline(test.outlineB)
            assertEquals(0, a.arcs.size)
            assertEquals(0, b.arcs.size)
            for (clearance in mutableListOf(-1, 0, 200000, 2000000)) {
                checkCollisionParity(a, b, clearance)
                checkCollisionParity(b, a, clearance)
            }
        }
    }

    @Test
    fun collideRealContourGateBoundaries() {
        val poly = kicadZone("issue5093.kicad_polys", 3)
        val sourceA = poly.outline(0)
        val sourceB = poly.outline(1)
        val sizes = mutableListOf(Pair(31, 133), Pair(32, 128), Pair(66, 63), Pair(63, 65), Pair(64, 64))
        assertEquals(265, sourceA.segmentCount)
        assertEquals(307, sourceB.segmentCount)
        for ((countA, countB) in sizes) {
            for (startA in mutableListOf(0, sourceA.segmentCount - countA)) {
                val a = extractSubchain(sourceA, startA, countA)
                val b = extractSubchain(sourceB, 0, countB)
                for (clearance in mutableListOf(-1, 0, 200000, 2000000)) {
                    checkCollisionParity(a, b, clearance)
                    checkCollisionParity(b, a, clearance)
                }
            }
        }
    }

    @Test
    fun collideRealContourSharedSegments() {
        val poly = kicadZone("issue5093.kicad_polys", 3)
        val source = poly.outline(0)
        val a = extractSubchain(source, 0, 64)
        val b = extractSubchain(source, 32, 128)
        checkCollisionParity(a, b, 0)
        checkCollisionParity(b, a, 0)
    }

    @Test
    fun segmentIndexRealContourCandidateSet() {
        val poly = kicadZone("One-Air-Max.kicad_polys", 18)
        val contour = poly.outline(0)
        val segments = mutableListOf<Segment>()
        for (i in 0 until contour.segmentCount) {
            segments.add(contour.segment(i))
        }
        val index = BoxIndex.ofSides(contour.points)
        assertTrue(index.size > 256)
        for (queryIndex in 0 until segments.size step 17) {
            val query = segments[queryIndex]
            for (padding in mutableListOf(0, 200000, 2000000)) {
                val expected = mutableListOf<Int>()
                val minX = minOf(query.a.x, query.b.x).toLong() - padding
                val minY = minOf(query.a.y, query.b.y).toLong() - padding
                val maxX = maxOf(query.a.x, query.b.x).toLong() + padding
                val maxY = maxOf(query.a.y, query.b.y).toLong() + padding
                for (i in 0 until segments.size) {
                    val segment = segments[i]
                    if (maxOf(segment.a.x, segment.b.x) >= minX && minOf(segment.a.x, segment.b.x) <= maxX &&
                        maxOf(segment.a.y, segment.b.y) >= minY &&
                        minOf(segment.a.y, segment.b.y) <= maxY
                    ) {
                        expected.add(i)
                    }
                }
                val actual = mutableListOf<Int>()
                index.forEach(Box.ofCorners(query.a, query.b).inflated(padding)) { actual.add(it) }
                actual.sort()
                assertEquals(expected, actual)
            }
        }
        var calls = 0
        index.all(Box.EVERYTHING) {
            calls++
            false
        }
        assertEquals(1, calls)
    }

    @Test
    fun collideLineToLine() {
        val lineA = Polyline()
        lineA.add(Point(0, 0))
        lineA.add(Point(10, 0))
        val lineB = Polyline()
        lineB.add(Point(5, 5))
        lineB.add(Point(5, -5))
        val contact = Contact()
        val collided = lineA.collides(lineB, 0, contact)
        assertTrue(collided)
        assertEquals(0, contact.distance)
        assertEquals(Point(5, 0), contact.at)
    }

    @Test
    fun collideLineToArc() {
        val lineA = Polyline()
        lineA.add(Point(0, 0))
        lineA.add(Point(10, 0))
        val arcB = Polyline()
        arcB.add(Arc(Point(5, 5), Point(6, 4), Point(7, 0)))
        val contact = Contact()
        val collided = lineA.collides(arcB, 0, contact)
        assertTrue(collided)
        assertEquals(0, contact.distance)
        assertEquals(Point(7, 0), contact.at)
    }

    @Test
    fun collideArcToArc() {
        val arcA = Polyline()
        arcA.add(Arc(Point(0, 0), Point(10, 0), Point(5, 5)))
        val arcB = Polyline()
        arcB.add(Arc(Point(5, 5), Point(5, -5), Point(10, 0)))
        val contact = Contact()
        val collided = arcA.collides(arcB, 0, contact)
        assertTrue(collided)
        assertEquals(0, contact.distance)
        assertEquals(Point(5, 5), contact.at)
    }

    @Test
    fun collideWithClearance() {
        val lineA = Polyline()
        lineA.add(Point(0, 0))
        lineA.add(Point(10, 0))
        val lineB = Polyline()
        lineB.add(Point(5, 6))
        lineB.add(Point(-5, 6))
        val contact = Contact()
        val collided = lineA.collides(lineB, 7, contact)
        assertTrue(collided)
        assertEquals(6, contact.distance)
        assertEquals(Point(0, 0), contact.at)
    }

    @Test
    fun collideNoClearance() {
        val lineA = Polyline()
        lineA.add(Point(0, 0))
        lineA.add(Point(10, 0))
        val lineB = Polyline()
        lineB.add(Point(5, 6))
        lineB.add(Point(-5, 6))
        val contact = Contact()
        val collided = lineA.collides(lineB, 0, contact)
        assertFalse(collided)
        assertEquals(0, contact.distance)
    }
}

private fun extractSubchain(source: Polyline, start: Int, count: Int): Polyline =
    polyline(List(count + 1) { source[(start + it) % source.size] })

/** What asking every pair of sides says: how far apart the lines are and where the first one is nearest, or null. */
private fun referenceCollision(a: Polyline, b: Polyline, clearance: Int): Pair<Int, Point>? {
    if (b.isClosed && b.contains(a[0], 0)) return 0 to a[0]
    if (a.isClosed && a.contains(b[0], 0)) return 0 to b[0]
    if (clearance < 0) return null
    val order = compareBy<Segment>({ it.a.x }, { it.a.y })
    val others = List(b.segmentCount, b::segment).sortedWith(order)
    var least = Int.MAX_VALUE
    var nearest = Point.ZERO
    for (side in List(a.segmentCount, a::segment).sortedWith(order)) {
        for (other in others) {
            val contact = Contact()
            if (side.collides(other, clearance, contact) && contact.distance < least) {
                least = contact.distance
                nearest = side.nearestPoint(other)
            }
        }
    }
    return (least to nearest).takeIf { least == 0 || least < clearance }
}

private fun checkCollisionParity(a: Polyline, b: Polyline, clearance: Int) {
    val expected = referenceCollision(a, b, clearance)
    val contact = Contact()
    assertEquals(expected != null, a.collides(b, clearance))
    assertEquals(expected != null, a.collides(b, clearance, contact))
    if (expected == null) return
    assertEquals(expected.first, contact.distance)
    assertEquals(expected.second, contact.at)
}

private class CorpusCase(val file: String, val zone: Int, val outlineA: Int, val outlineB: Int)
