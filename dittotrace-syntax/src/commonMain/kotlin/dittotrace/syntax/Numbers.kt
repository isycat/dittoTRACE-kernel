package dittotrace.syntax

import dittotrace.maths.rounded
import kotlin.math.abs

/**
 * The number at the front of [bytes] between [start] and [end], and the place it ends. It is exact while its digits fit
 * a [Long], which is how nearly every number of a design file is.
 */
class NumberScanner {
    /** Just past the number; [start][scan] itself where there is none. */
    var end: Int = 0
        private set
    private var bytes = ByteArray(0)
    private var start = 0
    private var digits = 0L
    private var digitCount = 0
    private var exponent = 0
    private var negative = false

    /** Reads the number that starts at [start], if there is one before [limit], and says whether there is. */
    fun scan(bytes: ByteArray, start: Int, limit: Int): Boolean {
        this.bytes = bytes
        this.start = start
        digits = 0
        digitCount = 0
        exponent = 0
        var i = start
        negative = i < limit && bytes[i].toInt() == MINUS
        if (isSign(i, limit)) i++
        var sawDigit = false
        var places = 0
        var sawPoint = false
        while (i < limit) {
            val c = bytes[i].toInt()
            if (c in ZERO..NINE) {
                sawDigit = true
                if (digitCount < LONG_DIGITS) digits = digits * TEN + (c - ZERO)
                if (digits != 0L) digitCount++
                if (sawPoint) places++
            } else if (c == DOT && !sawPoint) {
                sawPoint = true
            } else {
                break
            }
            i++
        }
        end = if (sawDigit) i else start
        exponent = -places
        if (sawDigit) readExponent(i, limit)
        return sawDigit
    }

    private fun isSign(i: Int, limit: Int) = i < limit && (bytes[i].toInt() == MINUS || bytes[i].toInt() == PLUS)

    private fun readExponent(from: Int, limit: Int) {
        if (from >= limit || bytes[from].toInt() or LOWER_CASE != 'e'.code) return
        var i = from + 1
        val isNegative = i < limit && bytes[i].toInt() == MINUS
        if (isSign(i, limit)) i++
        val first = i
        var value = 0
        while (i < limit && bytes[i].toInt() in ZERO..NINE) {
            if (value < LARGE_EXPONENT) value = value * TEN + (bytes[i].toInt() - ZERO)
            i++
        }
        if (i == first) return
        exponent += if (isNegative) -value else value
        end = i
    }

    /** The double nearest to the number. */
    fun toDouble(): Double {
        val size = when {
            digitCount > LONG_DIGITS || digits > EXACT_LIMIT -> slowDouble()
            exponent == 0 -> digits.toDouble()
            exponent in 1..EXACT_POWER -> digits * POWERS_OF_TEN[exponent]
            exponent in -EXACT_POWER..-1 -> digits / POWERS_OF_TEN[-exponent]
            digits == 0L -> 0.0
            else -> slowDouble()
        }
        return if (negative) -size else size
    }

    private fun slowDouble() = Decimal().run {
        read(bytes, start, end)
        toDouble()
    }

    /**
     * The number times 10^[places], rounded to a whole number and held within [limit]. Where the number has more places
     * than that, KiCad's own product decides the rounding.
     */
    fun toUnits(places: Int, limit: Int): Int {
        val shift = places + exponent
        if (shift in 0..<POWERS_OF_TEN_LONG.size && digitCount + shift <= LONG_DIGITS) {
            val size = minOf(digits * POWERS_OF_TEN_LONG[shift], limit.toLong()).toInt()
            return if (negative) -size else size
        }
        return (toDouble() * POWERS_OF_TEN[places]).coerceIn(-limit.toDouble(), limit.toDouble()).rounded()
    }

    private companion object {
        const val LONG_DIGITS = 18
        const val LOWER_CASE = 0x20
        const val LARGE_EXPONENT = 10000

        /** Whole numbers up to this and powers of ten up to [EXACT_POWER] are doubles, so one operation rounds once. */
        const val EXACT_LIMIT = 1L shl 53
        const val EXACT_POWER = 22
    }
}

internal val POWERS_OF_TEN = DoubleArray(23).also { powers ->
    powers[0] = 1.0
    for (i in 1 until powers.size) powers[i] = powers[i - 1] * TEN
}

private val POWERS_OF_TEN_LONG = LongArray(18).also { powers ->
    powers[0] = 1
    for (i in 1 until powers.size) powers[i] = powers[i - 1] * TEN
}

/** The number [text] starts with, to the nearest double; null where it starts with none. */
fun parseDouble(text: String): Double? {
    val bytes = text.encodeToByteArray()
    val scanner = NumberScanner()
    return if (scanner.scan(bytes, 0, bytes.size)) scanner.toDouble() else null
}

/** Appends [value] / 10^[places] with no zeros at its end. */
fun ByteSink.fixed(value: Long, places: Int) {
    if (value < 0) byte(MINUS)
    var size = abs(value)
    var left = places
    while (left > 0 && size % TEN == 0L) {
        size /= TEN
        left--
    }
    val whole = size / POWERS_OF_TEN_LONG[left]
    whole(whole)
    if (left == 0) return
    byte(DOT)
    val rest = size % POWERS_OF_TEN_LONG[left]
    for (i in left - 1 downTo 0) byte(ZERO + (rest / POWERS_OF_TEN_LONG[i] % TEN).toInt())
}

/** Appends [value], which is not negative. */
fun ByteSink.whole(value: Long) {
    if (value >= TEN) whole(value / TEN)
    byte(ZERO + (value % TEN).toInt())
}

/** Appends [value] with [digits] significant digits and no zeros at its end, as C's `%.10g` writes it for ten. */
internal fun ByteSink.significant(value: Double, digits: Int) {
    if (specialValue(value)) return
    if (value < 0 || 1 / value < 0) byte(MINUS)
    val size = abs(value)
    if (size == 0.0) return byte(ZERO)
    if (shortSignificant(size, digits)) return
    val decimal = Decimal().apply { set(size) }
    val power = decimal.roundToSignificant(digits)
    if (power in SMALLEST_PLAIN_POWER until digits) return plain(decimal, power)
    byte(ZERO + decimal.digit(0))
    if (decimal.length > 1) byte(DOT)
    for (i in 1 until decimal.length) byte(ZERO + decimal.digit(i))
    byte('e'.code)
    byte(if (power < 0) MINUS else PLUS)
    if (abs(power) < TEN) byte(ZERO)
    whole(abs(power).toLong())
}

/** Appends [value] with up to [places] digits after its point and no zeros at its end. */
internal fun ByteSink.places(value: Double, places: Int) {
    if (specialValue(value)) return
    if (value < 0) byte(MINUS)
    val decimal = Decimal().apply { set(abs(value)) }
    plain(decimal, decimal.roundToPlaces(places))
}

/** Appends [value], which is finite, with the fewest digits that read back to the same value, and never with an exponent. */
fun ByteSink.exact(value: Double) {
    require(value.isFinite()) { "$value can not be written" }
    if (value < 0 || 1 / value < 0) byte(MINUS)
    val size = abs(value)
    if (size == 0.0) return byte(ZERO)
    if (size < EXACT_WHOLE && size == size.toLong().toDouble()) return whole(size.toLong())
    // Any number of so many digits comes back from a double, so where one with fewer is enough, this gives it.
    for (digits in SURE_DIGITS..MOST_DIGITS) {
        val decimal = Decimal().apply { set(size) }
        val power = decimal.roundToSignificant(digits)
        val text = ByteSink(NUMBER_ROOM).apply { plain(decimal, power) }.toByteArray()
        val same = NumberScanner().run { scan(text, 0, text.size) && toDouble() == size }
        if (same || digits == MOST_DIGITS) return bytes(text)
    }
}

private const val EXACT_WHOLE = 1e15
private const val SURE_DIGITS = 15
private const val MOST_DIGITS = 17

private fun ByteSink.specialValue(value: Double): Boolean {
    when {
        value.isNaN() -> ascii("nan")
        value == Double.POSITIVE_INFINITY -> ascii("inf")
        value == Double.NEGATIVE_INFINITY -> ascii("-inf")
        else -> return false
    }
    return true
}

private fun ByteSink.plain(decimal: Decimal, power: Int) {
    if (decimal.isZero || power < 0) byte(ZERO)
    if (decimal.isZero) return
    for (i in 0..power) byte(ZERO + decimal.digit(i))
    if (decimal.length <= power + 1) return
    byte(DOT)
    for (i in power + 1 until decimal.length) byte(ZERO + if (i < 0) 0 else decimal.digit(i))
}

/**
 * Writes [size] by way of a product of doubles, and says whether it could: it cannot where the product's own rounding
 * might decide the last digit.
 */
private fun ByteSink.shortSignificant(size: Double, digits: Int): Boolean {
    if (digits > SHORT_DIGITS || size < SMALLEST_SHORT || size >= POWERS_OF_TEN[digits]) return false
    var places = digits
    while (places > 0 && size * POWERS_OF_TEN[places] >= POWERS_OF_TEN[digits]) places--
    if (places == digits && size * POWERS_OF_TEN[places] < POWERS_OF_TEN[digits - 1]) return false
    val scaled = size * POWERS_OF_TEN[places]
    val whole = scaled.toLong()
    val rest = scaled - whole
    if (abs(rest - HALF) < UNSURE) return false
    fixed(if (rest > HALF) whole + 1 else whole, places)
    return true
}

private const val HALF = 0.5
private const val SHORT_DIGITS = 10
private const val SMALLEST_SHORT = 0.1

/** Far more than the error of a product below 10^[SHORT_DIGITS]. */
private const val UNSURE = 1e-4
private const val SMALLEST_PLAIN_POWER = -4
