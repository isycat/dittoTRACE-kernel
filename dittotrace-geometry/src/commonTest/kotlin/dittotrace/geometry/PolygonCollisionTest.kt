package dittotrace.geometry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PolygonCollisionTest {
    private val holey = PolygonSamples.holey
    private val inside = listOf(Point(10, 90), Point(15, 16), Point(40, 25), Point(0, 10))
    private val outside = listOf(Point(200, 200), Point(15, 12))

    @Test
    fun hasHoles() {
        assertFalse(polygonsOf(Polyline(closed = true)).hasHoles())
        assertTrue(holey.hasHoles())
    }

    @Test
    fun pointOnEdge() {
        for (p in listOf(Point(0, 50), Point(0, 10), Point(10, 11))) assertTrue(holey.isOnEdge(p), "$p")
        for (p in listOf(Point(12, 12), Point(90, 90), Point(200, 200))) assertFalse(holey.isOnEdge(p), "$p")
    }

    @Test
    fun pointInPolygonSet() {
        for (p in inside) assertTrue(holey.contains(p), "$p")
        for (p in outside) assertFalse(holey.contains(p), "$p")
    }

    @Test
    fun collide() {
        for (p in inside) assertTrue(holey.collides(p), "$p")
        for (p in outside) assertFalse(holey.collides(p), "$p")
        assertTrue(holey.collides(Point(-1, 10), 5))
        assertTrue(holey.collides(Point(11, 11), 5))
    }

    @Test
    fun collideVertex() {
        for (p in PolygonSamples.holeyPoints) assertNotNull(holey.cornerNear(p), "$p")
    }

    @Test
    fun collideVertexWithClearance() {
        for (p in PolygonSamples.holeyPoints) assertNotNull(holey.cornerNear(p + Point(1, 1), 2), "$p")
    }

    @Test
    fun collideSegments() {
        fun assertMeets(ax: Int, ay: Int, bx: Int, by: Int, at: Point?) {
            for (segment in listOf(Segment(ax, ay, bx, by), Segment(bx, by, ax, ay))) {
                val contact = Contact()
                assertEquals(at != null, holey.collides(segment, 0, contact), "$segment")
                if (at != null) assertEquals(at, contact.at, "$segment")
            }
        }
        assertMeets(90, 90, 110, 110, at = Point(100, 100))
        assertMeets(50, -10, 50, 50, at = Point(50, 0))
        assertMeets(80, 80, 90, 90, at = Point(85, 85))
        assertMeets(110, 110, 120, 120, at = null)
        assertMeets(100, 100, 110, 110, at = Point(100, 100))
    }

    @Test
    fun collideSegmentLocationNearMiss() {
        val square = polygonsOf(squareAt(1000, 1000, 1000))
        for (segment in listOf(
            Segment(1400, 950, 1600, 950),
            Segment(1400, 2050, 1600, 2050),
            Segment(950, 1400, 950, 1600),
            Segment(2050, 1400, 2050, 1600),
        )) {
            val contact = Contact()
            assertTrue(square.collides(segment, 100, contact))
            assertTrue(square.isOnEdge(contact.at), "${contact.at}")
            assertEquals(50, contact.distance)
        }
    }
}
