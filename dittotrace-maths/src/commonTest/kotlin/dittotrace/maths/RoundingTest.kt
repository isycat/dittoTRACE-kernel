package dittotrace.maths

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RoundingTest {
    @Test
    fun testRescaleInt64() {
        rescaled(10L, 10L, 1L, 100L)
        rescaled(10L, 10L, -1L, -100L)
        rescaled(10L, -10L, 1L, -100L)
        rescaled(10L, -10L, -1L, 100L)
        rescaled(1L, 9L, 1L, 9L)
        rescaled(1L, 9L, -1L, -9L)
        rescaled(1L, -9L, 1L, -9L)
        rescaled(1L, -9L, -1L, 9L)
        rescaled(10L, 10L, 2L, 50L)
        rescaled(10L, 10L, -2L, -50L)
        rescaled(10L, -10L, 2L, -50L)
        rescaled(10L, -10L, -2L, 50L)
        rescaled(1L, 9L, 2L, 5L)
        rescaled(1L, 9L, -2L, -5L)
        rescaled(1L, -9L, 2L, -5L)
        rescaled(1L, -9L, -2L, 5L)
        rescaled(1L, 17L, 4L, 4L)
        rescaled(1L, 17L, -4L, -4L)
        rescaled(1L, -17L, 4L, -4L)
        rescaled(1L, -17L, -4L, 4L)
        rescaled(1L, 19L, 4L, 5L)
        rescaled(1L, 19L, -4L, -5L)
        rescaled(1L, -19L, 4L, -5L)
        rescaled(1L, -19L, -4L, 5L)
        rescaled(1L, 0L, 4L, 0L)
        rescaled(1L, 0L, -4L, 0L)
        rescaled(-1L, 0L, 4L, 0L)
        rescaled(-1L, 0L, -4L, 0L)
        rescaled(3037000499L, 3037000499L, 1L, 9223372030926249001L)
        rescaled(3037000499L, 3037000499L, -1L, -9223372030926249001L)
        rescaled(3037000499L, -3037000499L, 1L, -9223372030926249001L)
        rescaled(3037000499L, -3037000499L, -1L, 9223372030926249001L)
        rescaled(9603838834L, 9603838834L, 10L, 9223372034944647956L)
        rescaled(9603838834L, 9603838834L, -10L, -9223372034944647956L)
        rescaled(9603838834L, -9603838834L, 10L, -9223372034944647956L)
        rescaled(9603838834L, -9603838834L, -10L, 9223372034944647956L)
        rescaled(MAX, 10L, 10L, MAX)
        rescaled(MAX, 10L, -10L, -MAX)
        rescaled(MAX, -10L, 10L, -MAX)
        rescaled(MAX, -10L, -10L, MAX)
        rescaled(MAX, 10L, MAX, 10L)
        rescaled(MAX, 10L, -MAX, -10L)
        rescaled(MAX, -10L, MAX, -10L)
        rescaled(MAX, -10L, -MAX, 10L)
        rescaled(MAX, MAX, MAX, MAX)
        rescaled(MAX, MAX, -MAX, -MAX)
        rescaled(MAX, -MAX, MAX, -MAX)
        rescaled(MAX, -MAX, -MAX, MAX)
    }

    @Test
    fun wideProductsAreDividedToTheNearest() {
        val random = Random(1)
        repeat(20_000) {
            val denominator = random.nextLong(1, 1L shl random.nextInt(2, 62))
            val value = random.nextLong(1, 1L shl random.nextInt(2, 62))
            val numerator = random.nextLong(-denominator, denominator + 1)
            val result = rescale(numerator, value, denominator)
            val twiceTheRest = Int128.ofProduct(2 * numerator, value) - Int128.ofProduct(2 * result, denominator)
            val limit = Int128.of(denominator)
            assertTrue(twiceTheRest <= limit && -twiceTheRest <= limit, "$numerator * $value / $denominator is not $result")
        }
    }

    private fun rescaled(numerator: Long, value: Long, denominator: Long, expected: Long) =
        assertEquals(expected, rescale(numerator, value, denominator), "$numerator * $value / $denominator")

    @Test
    fun kiRoundSaturates() {
        assertEquals(Int.MAX_VALUE, 1e30.rounded())
        assertEquals(Int.MIN_VALUE, (-1e30).rounded())
        assertEquals(Int.MAX_VALUE, Double.POSITIVE_INFINITY.rounded())
        assertEquals(Int.MIN_VALUE, Double.NEGATIVE_INFINITY.rounded())
        assertEquals(0, Double.NaN.rounded())
        assertEquals(Int.MAX_VALUE, 2147483647.4.rounded())
        assertEquals(Int.MAX_VALUE, 2147483647.5.rounded())
        assertEquals(Int.MIN_VALUE, (-2147483648.5).rounded())

        assertEquals(Long.MAX_VALUE, 1e19.roundedToLong())
        assertEquals(Long.MAX_VALUE, 9223372036854775808.0.roundedToLong())

        assertEquals(Int.MAX_VALUE, Long.MAX_VALUE.clampedToInt())
    }

    @Test
    fun halvesRoundAwayFromZero() {
        assertEquals(3, 2.5.rounded())
        assertEquals(-3, (-2.5).rounded())
        assertEquals(0, 0.49999999999999994.rounded())
        assertEquals(0, (-0.49999999999999994).rounded())
        assertEquals(-2147483648, (-2147483647.5).rounded())
        assertEquals(2251799813685249, 2251799813685248.5.roundedToLong())
    }

    @Test
    fun rescaleOfIntegersRoundsToNearest() {
        assertEquals(5, rescale(1, 9, 2))
        assertEquals(-5, rescale(1, -9, 2))
        assertEquals(4, rescale(1, -17, -4))
        assertEquals(2147483646, rescale(Int.MAX_VALUE, Int.MAX_VALUE - 1, Int.MAX_VALUE))
    }

    @Test
    fun rootsAreExact() {
        assertEquals(3037000499, squareRootFloor(MAX))
        assertEquals(3037000498, squareRootFloor(3037000499L * 3037000499L - 1))
        assertEquals(3037000499, squareRootFloor(-1))
        assertEquals(5, roundedHypotenuse(3, -4))
        assertEquals(3037000500, roundedHypotenuse(3037000499, 60000))
        assertEquals(3000000000, roundedHypotenuse(1800000000, 2400000000))
        assertEquals("13043817825332782212", roundedHypotenuse(Long.MIN_VALUE, Long.MIN_VALUE).toULong().toString())
    }
}

private const val MAX = Long.MAX_VALUE
