package dittotrace.geometry

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BoxIndexTest {
    @Test
    fun emptyAndDegenerateSegments() {
        assertTrue(found(emptyList(), Segment(Point(0, 0), Point(1, 1)), 0).isEmpty())
        val dot = Segment(Point(5, 5), Point(5, 5))
        val segments = listOf(dot, dot, Segment(Point(20, 20), Point(30, 30)))
        assertEquals(listOf(0, 1), found(segments, dot, 0))
    }

    @Test
    fun saturatesPaddedQueryBounds() {
        val min = Int.MIN_VALUE
        val max = Int.MAX_VALUE
        val segments = listOf(
            Segment(Point(min, min), Point(min + 1, min + 1)),
            Segment(Point(max - 1, max - 1), Point(max, max)),
            Segment(Point(-1, -1), Point(1, 1)),
        )
        fun dot(x: Int, y: Int) = Segment(Point(x, y), Point(x, y))
        assertEquals(listOf(0, 2), found(segments, dot(min + 1, min + 1), max))
        assertEquals(listOf(1, 2), found(segments, dot(max - 1, max - 1), max))
        val queries = listOf(dot(min, min), dot(min + 1, max - 1), Segment(Point(-1, -1), Point(1, 1)), dot(max, max))
        for (padding in listOf(0, 1, max)) {
            for (query in queries) {
                assertEquals(segments.indices.filter { overlap(segments[it], query, padding) }, found(segments, query, padding))
            }
        }
    }

    @Test
    fun negativePaddingMatchesZero() {
        val segments = listOf(Segment(Point(0, 0), Point(10, 0)), Segment(Point(100, 0), Point(110, 0)))
        val query = Segment(Point(5, 0), Point(5, 0))
        assertEquals(listOf(0), found(segments, query, 0))
    }

    private fun found(segments: List<Segment>, query: Segment, padding: Int): List<Int> = buildList {
        BoxIndex.of(segments.map { Box.ofCorners(it.a, it.b) }).forEach(Box.ofCorners(query.a, query.b).inflated(padding)) { add(it) }
    }.sorted()

    private fun overlap(item: Segment, query: Segment, padding: Int): Boolean {
        fun meet(a: Int, b: Int, c: Int, d: Int) =
            maxOf(a, b).toLong() >= minOf(c, d).toLong() - padding && minOf(a, b).toLong() <= maxOf(c, d).toLong() + padding
        return meet(item.a.x, item.b.x, query.a.x, query.b.x) && meet(item.a.y, item.b.y, query.a.y, query.b.y)
    }
}
