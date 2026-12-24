package dittotrace.maths

/** The high 64 bits of the 128-bit product of two signed values. */
fun multiplyHigh(x: Long, y: Long): Long {
    val xHigh = x shr WORD_BITS
    val yHigh = y shr WORD_BITS
    val xLow = x and WORD
    val yLow = y and WORD
    val middle = xHigh * yLow + ((xLow * yLow) ushr WORD_BITS)
    val carried = xLow * yHigh + (middle and WORD)
    return xHigh * yHigh + (middle shr WORD_BITS) + (carried shr WORD_BITS)
}

/** A 128-bit whole number in two's complement, for signs that must be exact; it wraps past its range as [Long] does. */
class Int128(val high: Long, val low: Long) : Comparable<Int128> {
    val sign: Int get() = if (high < 0) {
        -1
    } else if (high or low != 0L) {
        1
    } else {
        0
    }

    operator fun plus(other: Int128): Int128 {
        val sum = low + other.low
        return Int128(high + other.high + if (sum.toULong() < low.toULong()) 1 else 0, sum)
    }

    operator fun unaryMinus(): Int128 = Int128(high.inv() + if (low == 0L) 1 else 0, -low)

    operator fun minus(other: Int128): Int128 = this + -other

    operator fun times(factor: Long): Int128 {
        // The low word is read as unsigned: where its top bit is set, the signed product lacks one factor in the high word.
        val carried = multiplyHigh(low, factor) + if (low < 0) factor else 0
        return Int128(high * factor + carried, low * factor)
    }

    /** The low 128 bits of the product. */
    operator fun times(other: Int128): Int128 {
        val product = ofUnsignedProduct(low, other.low)
        return Int128(product.high + high * other.low + low * other.high, product.low)
    }

    override fun compareTo(other: Int128): Int =
        if (high != other.high) high.compareTo(other.high) else low.toULong().compareTo(other.low.toULong())

    internal fun compareUnsigned(other: Int128): Int =
        if (high != other.high) high.toULong().compareTo(other.high.toULong()) else low.toULong().compareTo(other.low.toULong())

    override fun equals(other: Any?): Boolean = other is Int128 && high == other.high && low == other.low

    override fun hashCode(): Int = HASH_FACTOR * high.hashCode() + low.hashCode()

    /** The nearest double, ties to even. */
    fun toDouble(): Double {
        val magnitude = if (high < 0) -this else this
        val value = if (magnitude.high == 0L) {
            magnitude.low.toULong().toDouble()
        } else {
            // The bits left off are kept as one bit below the rest, so that rounding once rounds the whole value.
            val shift = magnitude.high.countLeadingZeroBits()
            val top = if (shift == 0) magnitude.high else (magnitude.high shl shift) or (magnitude.low ushr (LONG_BITS - shift))
            val sticky = if (magnitude.low shl shift != 0L) 1L else 0L
            (top or sticky).toULong().toDouble() * Double.fromBits((LONG_BITS - shift + EXPONENT_BIAS).toLong() shl FRACTION_BITS)
        }
        return if (high < 0) -value else value
    }

    override fun toString(): String {
        if (high == low shr SIGN_BIT) return low.toString()
        var rest = if (high < 0) -this else this
        val digits = StringBuilder()
        while (rest.high != 0L || rest.low != 0L) {
            var remainder = 0L
            var high = 0L
            var low = 0L
            for (i in LONG_BITS * 2 - 1 downTo 0) {
                val bit = if (i >= LONG_BITS) rest.high ushr (i - LONG_BITS) else rest.low ushr i
                remainder = (remainder shl 1) or (bit and 1)
                high = (high shl 1) or (low ushr SIGN_BIT)
                low = low shl 1
                if (remainder >= TEN) {
                    remainder -= TEN
                    low = low or 1
                }
            }
            digits.append(remainder)
            rest = Int128(high, low)
        }
        if (high < 0) digits.append('-')
        return digits.reverse().toString()
    }

    companion object {
        val ZERO: Int128 = Int128(0, 0)

        fun of(value: Long): Int128 = Int128(value shr SIGN_BIT, value)

        fun ofProduct(x: Long, y: Long): Int128 = Int128(multiplyHigh(x, y), x * y)

        /** The product of two values read as unsigned. */
        internal fun ofUnsignedProduct(x: Long, y: Long): Int128 =
            Int128(multiplyHigh(x, y) + (if (x < 0) y else 0) + (if (y < 0) x else 0), x * y)
    }
}

private const val WORD = 0xFFFFFFFFL
private const val LONG_BITS = 64
private const val EXPONENT_BIAS = 1023
private const val FRACTION_BITS = 52
private const val HASH_FACTOR = 31
private const val TEN = 10L
