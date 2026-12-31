package dittotrace.maths

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Int128Test {
    private fun cross(ax: Long, ay: Long, bx: Long, by: Long) = Int128.ofProduct(ax, by) - Int128.ofProduct(ay, bx)

    private fun dot(ax: Long, ay: Long, bx: Long, by: Long) = Int128.ofProduct(ax, bx) + Int128.ofProduct(ay, by)

    @Test
    fun crossWideKnownValues() {
        assertEquals(-2.0, cross(3, 4, 5, 6).toDouble())
        assertEquals(39.0, dot(3, 4, 5, 6).toDouble())

        val d = 2200000000L
        assertEquals(-1, cross(d, d, d, -d).sign)
        assertEquals(1, cross(d, -d, d, d).sign)
        assertEquals(0, cross(d, d, d, d).sign)
        assertEquals(-2.0 * d * d, cross(d, d, d, -d).toDouble())

        val k = 3000000000L
        assertEquals(1.0, cross(k + 1, k, k + 2, k + 1).toDouble())
        assertEquals(-1.0, cross(k + 2, k + 1, k + 1, k).toDouble())
    }

    @Test
    fun int64Extremes() {
        val lo = Long.MIN_VALUE
        assertEquals(TWO_126, cross(lo, 0, 0, lo).toDouble())
        assertEquals(-TWO_126, cross(lo, 0, 0, Long.MAX_VALUE).toDouble())
        assertEquals(TWO_126, dot(lo, 0, lo, 0).toDouble())
    }

    @Test
    fun wordsToDoubleBorrowAndRounding() {
        assertEquals(0.0, Int128(0, 0).toDouble())
        assertEquals(TWO_64, Int128(0, -1).toDouble())
        assertEquals(TWO_64, Int128(1, 0).toDouble())
        assertEquals(-TWO_64, Int128(-1, 0).toDouble())
        assertEquals(-1.0, Int128(-1, -1).toDouble())

        // Past halfway between two doubles by the last bit alone.
        val up = TWO_64 + 4096.0
        assertEquals(up, Int128(1, 2049).toDouble())
        assertEquals(-up, Int128(-2, 2049L.inv() + 1).toDouble())

        assertEquals(TWO_64, Int128(1, 2048).toDouble())
    }

    @Test
    fun arithmeticHoldsForRandomValues() {
        val random = Random(4242)
        fun operand() = random.nextLong() shr random.nextInt(64)
        repeat(20000) {
            val a = operand()
            val b = operand()
            val c = operand() shr 32
            val sum = Int128.of(a) + Int128.of(b)
            assertEquals(Int128.ofProduct(a, c) + Int128.ofProduct(b, c), sum * c)
            assertEquals(sum * c, sum * Int128.of(c))
            assertEquals(Int128.of(a), sum - Int128.of(b))
            val expected = a.toDouble() * b.toDouble()
            assertEquals(expected, Int128.ofProduct(a, b).toDouble(), kotlin.math.abs(expected) * 1e-15)
        }
    }

    @Test
    fun writesDecimalDigits() {
        assertEquals("85070591730234615847396907784232501249", Int128.ofProduct(Long.MAX_VALUE, Long.MAX_VALUE).toString())
        assertEquals("-85070591730234615856620279821087277056", Int128.ofProduct(Long.MAX_VALUE - 0, Long.MIN_VALUE).toString())
        assertEquals("0", Int128.ZERO.toString())
        assertEquals("-7", Int128.of(-7).toString())
    }

    @Test
    fun wordsToDoubleAgainstInt128() {
        val random = Random(987)
        repeat(20000) { round ->
            var value = Int128(random.nextLong() ushr 1, random.nextLong())
            repeat(random.nextInt(3)) { value = Int128(value.high ushr (value.high.countTrailingZeroBits() / 2 + 20), value.low) }
            // Halves and other hard cases of rounding have many zeros at the end.
            if (round % 3 == 0) value = Int128(value.high, value.low and (-1L shl random.nextInt(64)))
            // Smaller ones are doubles as they are.
            if (value < Int128.of(1L shl 53)) return@repeat
            val nearest = value.toDouble()
            // Of the doubles next to each other the one at least as near as both neighbours; of two as near, the even one.
            val error = distance(value, nearest)
            for (step in listOf(-1, 1)) {
                val other = distance(value, Double.fromBits(nearest.toBits() + step))
                assertTrue(error < other || (error == other && nearest.toBits() % 2 == 0L), "$value")
            }
        }
    }

    private fun distance(value: Int128, double: Double): Int128 {
        val bits = double.toBits()
        val fraction = (bits and (1L shl 52) - 1) or (1L shl 52)
        val shift = (bits ushr 52).toInt() - 1075
        val whole = when {
            shift == 0 -> Int128.of(fraction)
            shift < 64 -> Int128(fraction ushr (64 - shift), fraction shl shift)
            else -> Int128(fraction shl (shift - 64), 0)
        }
        return (value - whole).let { if (it.sign < 0) -it else it }
    }
}

private const val TWO_64 = 18446744073709551616.0

/** 2^126. */
private const val TWO_126 = 8.507059173023462e+37
