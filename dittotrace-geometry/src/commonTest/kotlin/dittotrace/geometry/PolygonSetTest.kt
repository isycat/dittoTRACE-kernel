package dittotrace.geometry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PolygonSetTest {
    @Test
    fun removeNullSegments() {
        val inside = polygonsOf(polylineOf(0 to 0, 0 to 10, 10 to 10, 10 to 10, 10 to 10, 10 to 10, 10 to 0, closed = true))
        assertEquals(3, inside.removeRepeatedCorners())
        assertEquals(4, inside.cornerCount)
        val atEnd = polygonsOf(Polyline(closed = true))
        for (p in listOf(Point(0, 0), Point(0, 10), Point(0, 10), Point(10, 10), Point(10, 10), Point(10, 0), Point(10, 0), Point(0, 0))) {
            atEnd.outline(0).add(p, allowDuplicate = true)
        }
        assertEquals(4, atEnd.removeRepeatedCorners())
        assertEquals(4, atEnd.cornerCount)
    }

    @Test
    fun getNeighbourIndexes() {
        val set = polygonsOf(squareAt(0, 0, 10))
        assertEquals(4, set.cornerCount)
        assertEquals(listOf(3 to 1, 0 to 2, 1 to 3, 2 to 0), List(4, set::neighbours))
        assertNull(set.neighbours(4))
        assertNull(set.neighbours(-1))
    }

    @Test
    fun getNeighbourIndexesMultiOutline() {
        val set = polygonsOf(squareAt(0, 0, 10), squareAt(20, 0, 10))
        assertEquals(2, set.outlineCount)
        assertEquals(8, set.cornerCount)
        assertEquals(listOf(3 to 1, 2 to 0, 7 to 5, 6 to 4), listOf(0, 3, 4, 7).map(set::neighbours))
        assertNull(set.neighbours(8))
        assertNull(set.neighbours(-1))
    }
}
