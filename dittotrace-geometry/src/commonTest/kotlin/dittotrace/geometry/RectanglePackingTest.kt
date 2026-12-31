package dittotrace.geometry

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RectanglePackingTest {
    private fun boxes(sizes: List<Point>) = packed(sizes).zip(sizes) { at, size -> Box(at.x, at.y, at.x + size.x, at.y + size.y) }

    private fun Box.covers(other: Box) = left < other.right && other.left < right && top < other.bottom && other.top < bottom

    @Test
    fun equalSquaresFillASquare() {
        val boxes = boxes(List(9) { Point(100, 100) })
        assertEquals(Box(0, 0, 300, 300), boxes.reduce(Box::merged))
        assertEquals(9, boxes.map { it.origin }.toSet().size)
    }

    @Test
    fun rectanglesAreCloseTogetherAndApart() {
        for (seed in 1..20) {
            val random = Random(seed)
            val sizes = List(60) { Point(random.nextInt(1, 4_000_000), random.nextInt(1, 3_000_000)) }
            val boxes = boxes(sizes)
            for (i in boxes.indices) for (j in 0..<i) assertTrue(!boxes[i].covers(boxes[j]), "$seed: ${boxes[i]}, ${boxes[j]}")
            val whole = boxes.reduce(Box::merged)
            val used = sizes.sumOf { it.x.toDouble() * it.y } / (whole.width.toDouble() * whole.height)
            assertTrue(used > 0.75, "$seed: $used")
        }
    }

    @Test
    fun oddCasesHaveAPlaceToo() {
        assertEquals(emptyList(), packed(emptyList()))
        assertEquals(listOf(Point.ZERO, Point.ZERO), packed(listOf(Point(0, 5), Point(1, 1))))
        val pair = boxes(listOf(Point(1, 1), Point(1, 1))).reduce(Box::merged)
        assertEquals(2, pair.width * pair.height)
        val long = boxes(listOf(Point(1_000_000_000, 10), Point(10, 1_000_000_000)))
        assertTrue(!long[0].covers(long[1]))
    }
}
