package dittotrace.syntax

/**
 * A decimal number of any length, 0.d₁d₂d₃… · 10^[point], for the few numbers a [Double] calculation cannot settle.
 * Multiplying or dividing by a power of two is exact, so both directions between text and [Double] round once.
 */
internal class Decimal {
    private val digits = ByteArray(MAX_DIGITS)
    private var count = 0
    private var point = 0

    /** Whether digits other than zero were dropped past the last one held. */
    private var truncated = false

    /** Reads the digits of [bytes] from [start] to [end], which hold a number of the form `[+-]digits[.digits][e[+-]digits]`. */
    fun read(bytes: ByteArray, start: Int, end: Int) {
        count = 0
        point = 0
        truncated = false
        var sawPoint = false
        var i = start
        while (i < end) {
            when (val c = bytes[i].toInt()) {
                in ZERO..NINE -> {
                    if (c != ZERO || count > 0) addDigit(c - ZERO)
                    if (!sawPoint && count > 0) point++
                    if (sawPoint && count == 0) point--
                }
                DOT -> sawPoint = true
                PLUS, MINUS -> Unit
                else -> {
                    point += exponent(bytes, i + 1, end)
                    i = end
                }
            }
            i++
        }
        trim()
    }

    private fun addDigit(digit: Int) {
        if (count < MAX_DIGITS) {
            digits[count++] = digit.toByte()
        } else if (digit != 0) {
            truncated = true
        }
    }

    private fun exponent(bytes: ByteArray, start: Int, end: Int): Int {
        val negative = bytes[start].toInt() == MINUS
        var value = 0
        for (i in start until end) {
            val c = bytes[i].toInt()
            if (c in ZERO..NINE && value < LARGE_EXPONENT) value = value * TEN + (c - ZERO)
        }
        return if (negative) -value else value
    }

    /** Takes the exact value of [value], which is finite and not negative. */
    fun set(value: Double) {
        val bits = value.toRawBits()
        val exponent = (bits ushr MANTISSA_BITS).toInt()
        val fraction = bits and MANTISSA_MASK
        var mantissa = if (exponent == 0) fraction else fraction or (1L shl MANTISSA_BITS)
        count = 0
        while (mantissa != 0L) {
            digits[count++] = (mantissa % TEN).toByte()
            mantissa /= TEN
        }
        digits.reverse(0, count)
        point = count
        truncated = false
        trim()
        shift(maxOf(exponent, 1) - EXPONENT_BIAS - MANTISSA_BITS)
    }

    /** The nearest [Double], ties to even. */
    fun toDouble(): Double {
        if (count == 0 || point < SMALLEST_POINT) return 0.0
        if (point > LARGEST_POINT) return Double.POSITIVE_INFINITY
        var exponent = 0
        while (point > 0) {
            val by = if (point >= POWERS_IN_POINT.size) MAX_SHIFT_STEP else POWERS_IN_POINT[point]
            shift(-by)
            exponent += by
        }
        while (point < 0 || (point == 0 && digits[0] < HALF_DIGIT)) {
            val by = if (-point >= POWERS_IN_POINT.size) MAX_SHIFT_STEP else POWERS_IN_POINT[-point]
            shift(by)
            exponent -= by
        }
        // The value is now in [0.5, 1); a double's mantissa is in [1, 2).
        exponent--
        if (exponent < 1 - EXPONENT_BIAS) {
            shift(exponent + EXPONENT_BIAS - 1)
            exponent = 1 - EXPONENT_BIAS
        }
        shift(MANTISSA_BITS + 1)
        var mantissa = roundedWhole()
        if (mantissa == 2L shl MANTISSA_BITS) {
            mantissa = mantissa shr 1
            exponent++
        }
        if (exponent > EXPONENT_BIAS) return Double.POSITIVE_INFINITY
        val isSubnormal = mantissa and (1L shl MANTISSA_BITS) == 0L
        val biased = if (isSubnormal) 0L else (exponent + EXPONENT_BIAS).toLong()
        return Double.fromBits((mantissa and MANTISSA_MASK) or (biased shl MANTISSA_BITS))
    }

    /** The power of ten of the first digit, once rounded to [significant] digits; [digit] then reads the digits. */
    fun roundToSignificant(significant: Int): Int {
        round(significant)
        return point - 1
    }

    /** Rounds to [places] digits after the decimal point and gives the power of ten of the first digit left. */
    fun roundToPlaces(places: Int): Int {
        round(point + places)
        return point - 1
    }

    val isZero: Boolean get() = count == 0

    /** How many digits are held, none of them a zero at the end. */
    val length: Int get() = count

    /** The digit at [index], zero past the last. */
    fun digit(index: Int): Int = if (index < count) digits[index].toInt() else 0

    private fun roundedWhole(): Long {
        var value = 0L
        for (i in 0 until point) value = value * TEN + digit(i)
        return if (roundsUp(point)) value + 1 else value
    }

    private fun roundsUp(keep: Int): Boolean {
        if (keep !in 0 until count) return false
        val isTie = digits[keep] == HALF_DIGIT && keep + 1 == count && !truncated
        return if (isTie) keep > 0 && digits[keep - 1] % 2 != 0 else digits[keep] >= HALF_DIGIT
    }

    private fun round(keep: Int) {
        if (keep < 0) count = 0
        if (keep !in 0 until count) return
        if (!roundsUp(keep)) {
            count = keep
            trim()
            return
        }
        var last = keep - 1
        while (last >= 0 && digits[last] == LAST_DIGIT) last--
        if (last < 0) {
            digits[0] = 1
            count = 1
            point++
        } else {
            digits[last]++
            count = last + 1
        }
    }

    /** Multiplies by 2^[by]. */
    private fun shift(by: Int) {
        var left = by
        while (left > MAX_SHIFT) {
            shiftLeft(MAX_SHIFT)
            left -= MAX_SHIFT
        }
        while (left < -MAX_SHIFT) {
            shiftRight(MAX_SHIFT)
            left += MAX_SHIFT
        }
        if (left > 0) shiftLeft(left)
        if (left < 0) shiftRight(-left)
    }

    private fun shiftRight(by: Int) {
        var read = 0
        var rest = 0L
        while (rest shr by == 0L) {
            if (read >= count) {
                if (rest == 0L) {
                    count = 0
                    return
                }
                while (rest shr by == 0L) {
                    rest *= TEN
                    read++
                }
                break
            }
            rest = rest * TEN + digits[read++]
        }
        point -= read - 1
        val mask = (1L shl by) - 1
        var write = 0
        while (read < count) {
            val digit = (rest shr by).toInt()
            rest = (rest and mask) * TEN + digits[read++]
            digits[write++] = digit.toByte()
        }
        while (rest > 0) {
            val digit = (rest shr by).toInt()
            rest = (rest and mask) * TEN
            if (write < MAX_DIGITS) {
                digits[write++] = digit.toByte()
            } else if (digit > 0) {
                truncated = true
            }
        }
        count = write
        trim()
    }

    private fun shiftLeft(by: Int) {
        if (count == 0) return
        val scratch = ByteArray(EXTRA_DIGITS)
        var carry = 0L
        for (i in count - 1 downTo 0) {
            carry += digits[i].toLong() shl by
            digits[i] = (carry % TEN).toByte()
            carry /= TEN
        }
        var extra = 0
        while (carry > 0) {
            scratch[extra++] = (carry % TEN).toByte()
            carry /= TEN
        }
        if (extra > 0) {
            val kept = minOf(count, MAX_DIGITS - extra)
            for (i in kept until count) if (digits[i] != 0.toByte()) truncated = true
            digits.copyInto(digits, extra, 0, kept)
            for (i in 0 until extra) digits[i] = scratch[extra - 1 - i]
            count = kept + extra
            point += extra
        }
        trim()
    }

    private fun trim() {
        while (count > 0 && digits[count - 1] == 0.toByte()) count--
        if (count == 0) point = 0
    }

    private companion object {
        /** No double needs more digits than this to be told from the point halfway to the next. */
        const val MAX_DIGITS = 800
        const val EXTRA_DIGITS = 20

        /** The most binary places one pass can shift by without overflowing a [Long]. */
        const val MAX_SHIFT = 59
        const val MAX_SHIFT_STEP = 27

        /** Powers of ten past which every value is zero or infinite. */
        const val SMALLEST_POINT = -330
        const val LARGEST_POINT = 310
        const val LARGE_EXPONENT = 10000

        const val HALF_DIGIT: Byte = 5
        const val LAST_DIGIT: Byte = 9

        /** The binary places in 10^index, rounded down. */
        val POWERS_IN_POINT = intArrayOf(1, 3, 6, 9, 13, 16, 19, 23, 26)
    }
}

internal const val MANTISSA_BITS = 52
internal const val MANTISSA_MASK = (1L shl MANTISSA_BITS) - 1
internal const val EXPONENT_BIAS = 1023
internal const val TEN = 10

internal const val ZERO = '0'.code
internal const val NINE = '9'.code
internal const val DOT = '.'.code
internal const val PLUS = '+'.code
internal const val MINUS = '-'.code
