package dittotrace.geometry

import kotlin.test.Test
import kotlin.test.assertContentEquals

class SpreadingTest {
    @Test
    fun distributeGapsNoChangeNeeded() =
        assertContentEquals(intArrayOf(0, 0, 0), movesForEqualGaps(intArrayOf(0, 200, 400), intArrayOf(100, 300, 500)))

    @Test
    fun distributeGapsSimpleShiftNeeded() =
        assertContentEquals(intArrayOf(0, 51, 0), movesForEqualGaps(intArrayOf(0, 149, 400), intArrayOf(100, 249, 500)))

    @Test
    fun distributeGapsRounding() =
        assertContentEquals(intArrayOf(0, 33, 167, 0), movesForEqualGaps(intArrayOf(-100, 0, 0, 300), intArrayOf(0, 100, 100, 400)))

    @Test
    fun distributePointsNoChangeNeeded() =
        assertContentEquals(intArrayOf(0, 0, 0, 0, 0), movesForEqualSteps(intArrayOf(0, 100, 200, 300, 400)))

    @Test
    fun distributePointsSimpleShiftNeeded() = assertContentEquals(intArrayOf(0, 51, 0), movesForEqualSteps(intArrayOf(0, 49, 200)))

    @Test
    fun distributePointsRounding() = assertContentEquals(intArrayOf(0, 33, 67, 0), movesForEqualSteps(intArrayOf(0, 0, 0, 100)))
}
