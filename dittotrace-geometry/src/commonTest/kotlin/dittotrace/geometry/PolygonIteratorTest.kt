package dittotrace.geometry

import kotlin.test.Test
import kotlin.test.assertEquals

class PolygonIteratorTest {
    private val holey = PolygonSamples.holey
    private val points = PolygonSamples.holeyPoints

    @Test
    fun vertexIterator() = assertEquals(points, List(holey.cornerCount, holey::corner))

    @Test
    fun segmentIterator() {
        val sides = listOf(0..3, 4..8, 9..11).flatMap { ring ->
            ring.map { Segment(points[it], points[if (it == ring.last) ring.first else it + 1]) }
        }
        assertEquals(sides, holey.segments())
    }

    @Test
    fun emptyPolygon() = assertEquals(emptyList(), PolygonSet().segments())

    @Test
    fun uniqueVertex() {
        val point = Point(100, 50)
        assertEquals(listOf(Segment(point, point)), polygonsOf(polyline(listOf(point), closed = true)).segments())
    }

    @Test
    fun totalVertices() {
        assertEquals(0, PolygonSet().cornerCount)
        assertEquals(1, polygonsOf(polyline(listOf(Point(100, 50)), closed = true)).cornerCount)
        assertEquals(0, polygonsOf(Polyline(closed = true), Polyline(closed = true), Polyline(closed = true)).cornerCount)
        assertEquals(12, holey.cornerCount)
    }

    @Test
    fun removeNullSegments() {
        val corners = listOf(Point(100, 100), Point(0, 100), Point(0, 0))
        for (repeated in corners) {
            val set = polygonsOf(polyline(corners.flatMap { if (it == repeated) listOf(it, it) else listOf(it) }, closed = true))
            assertEquals(4, set.cornerCount)
            assertEquals(1, set.removeRepeatedCorners())
            assertEquals(corners, List(set.cornerCount, set::corner))
        }
    }
}
