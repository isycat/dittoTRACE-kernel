package dittotrace.geometry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DogboneTest {
    @Test
    fun simpleRightAngleAtOrigin() {
        val first = Segment(Point(0, 0), Point(100000, 0))
        val second = Segment(Point(0, 0), Point(0, 100000))
        val result = assertNotNull(dogbone(first, second, 10000, slots = false))
        assertEquals(Point(0, 0), result.cut.piece.mid)
        assertEquals(setOf(Point(14142, 0), Point(0, 14142)), setOf(result.cut.piece.start, result.cut.piece.end))
        assertTrue(haveSameEnds(Segment(Point(14142, 0), Point(100000, 0)), assertNotNull(result.cut.first)))
        assertTrue(haveSameEnds(Segment(Point(0, 14142), Point(0, 100000)), assertNotNull(result.cut.second)))
        assertFalse(result.isNarrow)
    }
}
