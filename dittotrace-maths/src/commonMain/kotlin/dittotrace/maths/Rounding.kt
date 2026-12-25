package dittotrace.maths

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The nearest whole number, halves away from zero, as KiCad rounds: a value past the range of [Int] gives the range's
 * end, and NaN gives 0.
 */
fun Double.rounded(): Int {
    val whole = toInt()
    val rest = this - whole
    return when {
        rest >= HALF && whole != Int.MAX_VALUE -> whole + 1
        rest <= -HALF && whole != Int.MIN_VALUE -> whole - 1
        else -> whole
    }
}

/** [rounded], to a [Long]. */
fun Double.roundedToLong(): Long {
    val whole = toLong()
    val rest = this - whole
    return when {
        rest >= HALF && whole != Long.MAX_VALUE -> whole + 1
        rest <= -HALF && whole != Long.MIN_VALUE -> whole - 1
        else -> whole
    }
}

/**
 * The nearest whole number, halves to the even one, of a value below 2^51 either way. Adding a number so large that no fraction
 * fits beside it rounds in one step, where `round` and `toLong` are calls on some targets.
 */
fun Double.nearestEven(): Long = (this + ROUNDER).toRawBits() - ROUNDER.toRawBits()

private const val ROUNDER = 6755399441055744.0

/** This value, or the end of the range of [Int] it is past. */
fun Long.clampedToInt(): Int = coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()

/** [numerator]·[value]/[denominator] to the nearest whole number, halves away from zero. */
fun rescale(numerator: Int, value: Int, denominator: Int): Int {
    val product = numerator.toLong() * value
    val half = denominator / 2
    return ((if ((product < 0) != (denominator < 0)) product - half else product + half) / denominator).toInt()
}

/** [rescale] whose product may need 128 bits. The result keeps its low 64 bits where it needs more. */
fun rescale(numerator: Long, value: Long, denominator: Long): Long {
    val product = numerator * value
    val high = multiplyHigh(numerator, value)
    val half = denominator / 2
    if (high == product shr SIGN_BIT && product in -SAFE_SUM..SAFE_SUM) {
        return (if ((product < 0) != (denominator < 0)) product - half else product + half) / denominator
    }
    val negative = (high < 0) != (denominator < 0)
    var lo = product
    var hi = high
    if (high < 0) {
        lo = -lo
        hi = hi.inv() + if (lo == 0L) 1 else 0
    }
    val divisor = unsignedAbs(denominator)
    val sum = lo + (divisor ushr 1)
    if (sum.toULong() < lo.toULong()) hi++
    val quotient = divideWide(hi, sum, divisor)
    return if (negative) -quotient else quotient
}

/** The low 64 bits of the unsigned 128-bit value [hi]:[lo] over the unsigned [divisor], rounded down. */
private fun divideWide(hi: Long, lo: Long, divisor: Long): Long {
    val estimate = (hi.toDouble() * WORD + lo.toULong().toDouble()) / divisor
    // The estimate of a quotient this small is off by one at most, which the rest tells.
    if (estimate < SMALL_QUOTIENT && divisor in 1..SMALL_DIVISOR) {
        val quotient = estimate.toLong()
        val rest = lo - quotient * divisor
        return if (rest < 0) {
            quotient - 1
        } else if (rest >= divisor) {
            quotient + 1
        } else {
            quotient
        }
    }
    var rest = hi.toULong() % divisor.toULong()
    var quotient = 0L
    for (i in SIGN_BIT downTo 0) {
        val carry = rest shr SIGN_BIT != 0uL
        rest = (rest shl 1) or ((lo ushr i) and 1).toULong()
        quotient = quotient shl 1
        if (carry || rest >= divisor.toULong()) {
            rest -= divisor.toULong()
            quotient = quotient or 1
        }
    }
    return quotient
}

private const val WORD = 18446744073709551616.0
private const val SMALL_QUOTIENT = 1125899906842624.0
private const val SMALL_DIVISOR = 1L shl 61

/** The square root of [x] rounded down; the largest root a [Long] has for a value below zero, as KiCad gives. */
fun squareRootFloor(x: Long): Long {
    if (x < 0) return LARGEST_ROOT
    var root = sqrt(x.toDouble()).toLong()
    while (root < LARGEST_ROOT && root * root < x) root++
    while (root > LARGEST_ROOT || root * root > x) root--
    return root
}

/** The size of [x] as an unsigned value, right for [Long.MIN_VALUE] too. */
fun unsignedAbs(x: Long): Long = if (x < 0) -x else x

/** √(x² + y²) to the nearest whole number, exactly, read as an unsigned value. */
fun roundedHypotenuse(x: Long, y: Long): Long {
    val ax = unsignedAbs(x)
    val ay = unsignedAbs(y)
    if (ax !in 0..LARGEST_ROOT || ay !in 0..LARGEST_ROOT) return wideHypotenuse(ax, ay)
    val sum = ax * ax + ay * ay
    val root = if (sum >= 0) squareRootFloor(sum) else unsignedRootFloor(sum)
    return if ((sum - root * root).toULong() > root.toULong()) root + 1 else root
}

/** The root, rounded down, of a value that needs all 64 bits. */
private fun unsignedRootFloor(value: Long): Long {
    val x = value.toULong()
    var root = sqrt(x.toDouble()).toULong().coerceAtMost(UInt.MAX_VALUE.toULong())
    while (root < UInt.MAX_VALUE.toULong() && (root + 1uL) * (root + 1uL) <= x) root++
    while (root * root > x) root--
    return root.toLong()
}

private fun wideHypotenuse(ax: Long, ay: Long): Long {
    val n = Int128.ofUnsignedProduct(ax, ax) + Int128.ofUnsignedProduct(ay, ay)
    var root = 0L
    for (bit in SIGN_BIT downTo 0) {
        val candidate = root or (1L shl bit)
        if (Int128.ofUnsignedProduct(candidate, candidate).compareUnsigned(n) <= 0) root = candidate
    }
    val rest = n - Int128.ofUnsignedProduct(root, root)
    return if (rest.high != 0L || rest.low.toULong() > root.toULong()) root + 1 else root
}

/**
 * Whether two values are equal but for the last place of the larger, or closer than [epsilon]: KiCad's comparison of
 * numbers that were computed.
 */
fun nearlyEqual(first: Double, second: Double, epsilon: Double = DOUBLE_EPSILON): Boolean {
    val difference = abs(first - second)
    return difference < epsilon || difference <= maxOf(abs(first), abs(second)) * epsilon
}

internal const val SIGN_BIT = 63

/** Two values up to this one add up to a [Long]. */
private const val SAFE_SUM = 1L shl 62

/** The largest root of a [Long]: ⌊√(2^63 − 1)⌋. */
private const val LARGEST_ROOT = 3037000499L

/** The gap between 1 and the next double. */
const val DOUBLE_EPSILON: Double = 2.220446049250313e-16

/**
 * [a]·[b] + [c], rounded once. The parts are added up exactly, and the last bit of the smaller one is made odd where
 * it lost anything, so that the last sum cannot round the wrong way.
 */
fun fusedMultiplyAdd(a: Double, b: Double, c: Double): Double {
    val product = a * b
    val productRest = productRest(a, b, product)
    val low = productRest + c
    val lowRest = sumRest(productRest, c, low)
    val high = product + low
    val highRest = sumRest(product, low, high)
    val rest = highRest + lowRest
    val lost = sumRest(highRest, lowRest, rest)
    if (lost == 0.0 || rest.toRawBits() and 1L != 0L) return high + rest
    return high + Double.fromBits(rest.toRawBits() + if ((lost > 0) == (rest > 0)) 1 else -1)
}
