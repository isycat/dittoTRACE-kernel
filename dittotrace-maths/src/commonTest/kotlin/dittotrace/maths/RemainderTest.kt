package dittotrace.maths

import kotlin.test.Test
import kotlin.test.assertEquals

class RemainderTest {
    @Test
    fun theEvenOfTwoAsNearCounts() {
        val expected =
            mapOf(5.0 to 1.0, 6.0 to -2.0, 7.0 to -1.0, 2.0 to 2.0, 2.5 to -1.5, -6.0 to 2.0, -7.0 to 1.0, 0.0 to 0.0, 8.0 to 0.0)
        for ((x, left) in expected) assertEquals(left, remainderNearZero(x, 4.0), "$x")
        assertEquals(-2.0, remainderNearZero(-2.0, 4.0))
        assertEquals(2.0, remainderNearZero(-14.0, 4.0))
        assertEquals(Double.NaN, remainderNearZero(1.0, 0.0))
    }

    @Test
    fun nothingIsLostFarOut() {
        assertEquals(-1.0, remainderNearZero(9007199254740991.0, 4.0))
        assertEquals(0.25, remainderNearZero(1048576.25, 1.0))
        assertEquals(-0.5e308, remainderNearZero(1e308, 1.5e308))
    }
}
