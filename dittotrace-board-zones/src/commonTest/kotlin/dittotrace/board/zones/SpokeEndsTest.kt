package dittotrace.board.zones

import dittotrace.geometry.Box
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.RowIndex
import dittotrace.geometry.addCircle
import dittotrace.geometry.deflate
import dittotrace.geometry.inflate
import dittotrace.geometry.simplify
import dittotrace.geometry.subtract
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpokeEndsTest {
    @Test
    fun endsAreFoundOnTheCopperThatTheWholeFillWouldKeep() {
        val random = Random(1)
        val fill = PolygonSet(Box.ofCorners(Point(0, 0), Point(SIZE, SIZE)))
        fun discs(count: Int) = PolygonSet().also { discs ->
            repeat(count) { discs.addCircle(random.place(), random.nextInt(100_000, 900_000), ERROR, ErrorSide.OUTSIDE) }
            discs.simplify()
        }
        val holes = discs(200)
        val others = discs(20)
        val ends = List(3000) { random.place() }
        val copper = fill.copy()
        copper.subtract(holes)
        copper.subtract(others)
        copper.deflate(HALF, CornerStyle.CHAMFERED, ERROR)
        copper.inflate(HALF, CornerStyle.CHAMFERED, ERROR)
        val index = RowIndex(copper)
        val expected = ends.map { index.contains(it, 1) }
        assertTrue(true in expected && false in expected)
        assertEquals(expected, SpokeEnds(fill, holes, others, HALF, ERROR).areOnCopper(ends).toList())
    }

    private fun Random.place() = Point(nextInt(-SIZE / 10, SIZE / 10 * 11), nextInt(-SIZE / 10, SIZE / 10 * 11))

    private companion object {
        const val SIZE = 20_000_000
        const val HALF = 124_000
        const val ERROR = 5000
    }
}
