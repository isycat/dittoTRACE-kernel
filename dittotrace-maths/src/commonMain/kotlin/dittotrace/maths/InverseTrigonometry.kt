package dittotrace.maths

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.withSign

/** The arctangent glibc computes: see [sin]. */
fun atan(x: Double): Double {
    val u = abs(x)
    return when {
        x.isNaN() || u < ARCTANGENT_IS_X -> x

        u < SERIES_LIMIT -> {
            val v = x * x
            x + arctangentSeries(v) * (x * v)
        }

        u < 1.0 -> {
            val row = arctangentRow(u)
            val z = u - ARCTANGENT_TABLE[row]
            (ARCTANGENT_TABLE[row + 1] + arctangentStep(row, z) * z).withSign(x)
        }

        u < 1.0 / SERIES_LIMIT -> {
            val w = 1 / u
            val row = arctangentRow(w)
            val z = (w - ARCTANGENT_TABLE[row]) + inverseRest(w, u)
            ((HALF_PI - ARCTANGENT_TABLE[row + 1]) + (HALF_PI_REST - z * arctangentStep(row, z))).withSign(x)
        }

        u < ARCTANGENT_IS_FLAT -> {
            val w = 1 / u
            val v = w * w
            val high = HALF_PI - w
            val rest = (HALF_PI - high) - w
            (high + (((HALF_PI_REST + rest) - inverseRest(w, u)) - arctangentSeries(v) * (w * v))).withSign(x)
        }

        else -> HALF_PI.withSign(x)
    }
}

/** What 1/[u] loses when it is rounded to [w]. */
private fun inverseRest(w: Double, u: Double): Double {
    val product = w * u
    return w * ((1 - product) - productRest(w, u, product))
}

private fun arctangentSeries(v: Double): Double = A3 + v * (A5 + v * (A7 + v * (A9 + v * (A11 + v * A13))))

/** Where the table's row nearest [u], from 1/16 to 1, begins. */
private fun arctangentRow(u: Double): Int = (((WHOLE + STEPS_PER_UNIT * u) - WHOLE).toInt() - FIRST_STEP) * ARCTANGENT_ROW

/** The change of the arctangent [z] past a row's point, over [z]. */
private fun arctangentStep(row: Int, z: Double): Double = ARCTANGENT_TABLE[row + 2] + z * arctangentCurve(row, z)

/** What [arctangentStep] adds to the slope at the row's point, over [z]. */
private fun arctangentCurve(row: Int, z: Double): Double {
    val c2 = ARCTANGENT_TABLE[row + 3]
    val c3 = ARCTANGENT_TABLE[row + 4]
    val c4 = ARCTANGENT_TABLE[row + 5]
    val c5 = ARCTANGENT_TABLE[row + 6]
    return c2 + z * (c3 + z * (c4 + z * c5))
}

/** The angle of the point ([x], [y]) from the positive x axis, from -π to π, as glibc computes it: see [sin]. */
fun atan2(y: Double, x: Double): Double {
    if (isOnAxis(x) || isOnAxis(y)) return axisAngle(y, x)
    val apart = (magnitudeWord(y) and EXPONENT_WORD) - (magnitudeWord(x) and EXPONENT_WORD)
    if (apart >= FAR_APART) return HALF_PI.withSign(y)
    if (apart <= -FAR_APART) return (if (x > 0) abs(y) / abs(x) else PI).withSign(y)
    val isFlat = abs(y) < abs(x)
    val long = max(abs(x), abs(y))
    val short = min(abs(x), abs(y))
    val up = if (short < TINY) HUGE else 1.0
    val down = if (long * up > HUGE) TINY else 1.0
    val angle = angleOf(short * up * down, long * up * down, isFlat, isForward = x > 0)
    return angle.withSign(y)
}

private fun isOnAxis(coordinate: Double) = coordinate == 0.0 || !coordinate.isFinite()

/** The angle of a point above the x axis, from its [short] and [long] coordinate; [isFlat] where the long one is along the axis. */
private fun angleOf(short: Double, long: Double, isFlat: Boolean, isForward: Boolean): Double {
    val u = short / long
    val product = long * u
    val du = ((short - product) - productRest(long, u, product)) / long
    return when {
        !isFlat -> aroundTurn(HALF_PI, HALF_PI_REST, if (isForward) -1.0 else 1.0, u, du)
        isForward -> nearAxis(u, du)
        else -> aroundTurn(PI, PI_REST, -1.0, u, du)
    }
}

private fun nearAxis(u: Double, du: Double): Double {
    if (u < SERIES_LIMIT) {
        val v = u * u
        return u + (du + u * v * arctangentSeries(v))
    }
    val row = arctangentRow(u)
    val t = u - ARCTANGENT_TABLE[row]
    val v = t + du
    val dv = sumRest(t, du, v)
    val slope = ARCTANGENT_TABLE[row + 2]
    return ARCTANGENT_TABLE[row + 1] + (v * slope + (dv * slope + v * v * arctangentCurve(row, v)))
}

/** [turn] + [turnRest], with the arctangent of [u] + [du] added or taken away as [side] is 1 or -1. */
private fun aroundTurn(turn: Double, turnRest: Double, side: Double, u: Double, du: Double): Double {
    if (u < SERIES_LIMIT) {
        val v = u * u
        val series = u * v * arctangentSeries(v)
        val high = turn + side * u
        return high + (((turnRest + sumRest(turn, side * u, high)) + side * du) + side * series)
    }
    val row = arctangentRow(u)
    val v = (u - ARCTANGENT_TABLE[row]) + du
    return (turn + side * ARCTANGENT_TABLE[row + 1]) + (turnRest + side * (v * arctangentStep(row, v)))
}

/** The angle of a point on an axis, at the origin or infinitely far away, by C's rules. */
private fun axisAngle(y: Double, x: Double): Double {
    val backwards = x.toRawBits() < 0
    return when {
        x.isNaN() || y.isNaN() -> Double.NaN
        y == 0.0 -> (if (backwards) PI else 0.0).withSign(y)
        x == 0.0 -> HALF_PI.withSign(y)
        x.isInfinite() && y.isInfinite() -> (if (backwards) PI - QUARTER_PI else QUARTER_PI).withSign(y)
        x.isInfinite() -> (if (backwards) PI else 0.0).withSign(y)
        else -> HALF_PI.withSign(y)
    }
}

/** The arcsine glibc computes: see [sin]. */
fun asin(x: Double): Double {
    val k = magnitudeWord(x)
    val u = abs(x)
    return when {
        k < ARCSINE_IS_X -> x

        k < EIGHTH -> {
            val x2 = x * x
            x + arcsineSeries(x2) * (x2 * x)
        }

        k < NEAR_ONE -> {
            val step = arcsineStep(k)
            val terms = arcsineTerms(k)
            (ARCSINE_TABLE[step + terms + 2] + arcsineRise(step, terms, u - ARCSINE_TABLE[step])).withSign(x)
        }

        u < 1.0 -> {
            val z = HALF * (1.0 - u)
            val root = NearRoot(z)
            val y = (root.value + ROUND_TO_24) - ROUND_TO_24
            val rest = (z - y * y) / (root.refined + y)
            val cor = (HALF_PI_REST - 2.0 * rest) - 2.0 * (y + rest) * (arcsineSeries(z) * z)
            ((HALF_PI - 2.0 * y) + cor).withSign(x)
        }

        u == 1.0 -> HALF_PI.withSign(x)

        else -> Double.NaN
    }
}

/** The arccosine glibc computes: see [sin]. */
fun acos(x: Double): Double {
    val k = magnitudeWord(x)
    val u = abs(x)
    return when {
        k < ARCCOSINE_IS_QUARTER -> HALF_PI

        k < EIGHTH -> {
            val x2 = x * x
            val t = arcsineSeries(x2) * (x2 * x)
            val r = HALF_PI - x
            r + ((((HALF_PI - r) - x) + HALF_PI_REST) - t)
        }

        k < NEAR_ONE -> {
            val step = arcsineStep(k)
            val terms = arcsineTerms(k)
            val rise = arcsineRise(step, terms, u - ARCSINE_TABLE[step])
            val base = ARCSINE_TABLE[step + terms + 2]
            if (x > 0) (HALF_PI - base) + (HALF_PI_REST - rise) else (HALF_PI + base) + (HALF_PI_REST + rise)
        }

        u < 1.0 -> {
            val z = HALF * (1.0 - u)
            val root = NearRoot(z)
            val c = root.value
            val y = (ROUND_TO_27 * c + c) - ROUND_TO_27 * c
            val rest = (z - y * y) / (root.refined + y)
            val p = arcsineSeries(z) * z
            val half = if (x < 0) (HALF_PI - y) + ((HALF_PI_REST - rest) - (y + rest) * p) else y + (rest + p * (y + rest))
            half + half
        }

        u == 1.0 -> if (x > 0) 0.0 else PI

        else -> Double.NaN
    }
}

private fun arcsineSeries(x2: Double): Double = ((((F6 * x2 + F5) * x2 + F4) * x2 + F3) * x2 + F2) * x2 + F1

/** Where the arcsine's step for a magnitude from 1/8 to 31/32 begins, from its high word: the table's own layout. */
private fun arcsineStep(k: Int): Int {
    val terms = arcsineTerms(k)
    val size = terms + ARCSINE_ROW
    if (terms > LEAST_TERMS) return ARCSINE_BASES[terms - LEAST_TERMS - 1] + ((k and STEP_BITS) ushr STEP_SHIFT) * size
    val mantissa = k and MANTISSA_WORD
    return if (k < QUARTER) size * (mantissa ushr STEP_SHIFT + 2) else ARCSINE_QUARTER_BASE + size * (mantissa ushr STEP_SHIFT + 1)
}

/** The index in its step of the last coefficient of the arcsine's polynomial. */
private fun arcsineTerms(k: Int): Int {
    var terms = LEAST_TERMS
    for (limit in ARCSINE_LIMITS) if (k >= limit) terms++
    return terms
}

private fun arcsineRise(step: Int, terms: Int, xx: Double): Double {
    var sum = ARCSINE_TABLE[step + terms]
    for (i in terms - 1 downTo 2) sum = ARCSINE_TABLE[step + i] + xx * sum
    return ARCSINE_TABLE[step + 1] * xx + (xx * xx * sum + ARCSINE_TABLE[step + terms + 1])
}

/** The square root of [z], a value from 0 to 1/64, to a little past double precision once [value] is split. */
private class NearRoot(z: Double) {
    val value: Double
    val refined: Double

    init {
        val k = highWord(z)
        val power = Double.fromBits((ROOT_EXPONENT - (k ushr 21)).toLong() shl MANTISSA_BITS)
        val estimate = INVERSE_ROOT_TABLE[(k and 0x001fffff) ushr 14] * power
        val r = 1.0 - estimate * estimate * z
        val t = estimate * (R0 + r * (R1 + r * (R2 + r * R3)))
        value = t * z
        refined = value * (THREE_HALVES - HALF * t * value)
    }
}

internal const val PI = 3.141592653589793
private const val PI_REST = 1.2246467991473532e-16
private const val QUARTER_PI = 0.7853981633974483

private const val MANTISSA_BITS = 52
private const val MANTISSA_WORD = 0x000fffff
private const val EXPONENT_WORD = 0x7ff00000

/** 2^52: adding it rounds to a whole number. */
private const val WHOLE = 4503599627370496.0

private const val SERIES_LIMIT = 0.0625
private const val FIRST_STEP = 16
private const val ARCTANGENT_ROW = 7
private const val ARCTANGENT_IS_X = 1.2904777690891933e-08
private const val ARCTANGENT_IS_FLAT = 5805361265115136.0
private const val A3 = -0.3333333333333333
private const val A5 = 0.19999999999998855
private const val A7 = -0.14285714283953163
private const val A9 = 0.11111109821886427
private const val A11 = -0.09090424391727987
private const val A13 = 0.07601836584380736

/** 57 binary orders of magnitude, in a high word: the smaller coordinate no longer turns the angle. */
private const val FAR_APART = 59768832

/** 2^500 and its inverse: coordinates beyond them are scaled before they are multiplied. */
private const val HUGE = 3.273390607896142e+150
private const val TINY = 3.054936363499605e-151

// High words of the magnitudes where glibc changes method.
private const val ARCSINE_IS_X = 0x3e500000
private const val ARCCOSINE_IS_QUARTER = 0x3c880000
private const val EIGHTH = 0x3fc00000
private const val NEAR_ONE = 0x3fef0000
private const val STEP_BITS = 0x000fe000
private const val STEP_SHIFT = 13
private const val QUARTER = 0x3fd00000

/** What a step of the arcsine's table holds beside its coefficients. */
private const val ARCSINE_ROW = 5
private const val LEAST_TERMS = 6

/** Where the arcsine takes one term more each. */
private val ARCSINE_LIMITS = intArrayOf(0x3fe00000, 0x3fe80000, 0x3fed8000, 0x3fee8000)

/** Where the steps begin that count from 1/4, and those with 7 to 10 terms, less what their leading bits add. */
private const val ARCSINE_QUARTER_BASE = 352
private val ARCSINE_BASES = intArrayOf(1056, 992, 884, 768)

/** The exponent of 2^511, less half the root's own: see [NearRoot]. */
private const val ROOT_EXPONENT = 511 + 1023

private const val ROUND_TO_24 = 16777216.0
private const val ROUND_TO_27 = 134217728.0
private const val THREE_HALVES = 1.5
private const val F1 = 1.66666666666664110590506577996662E-01
private const val F2 = 7.50000000026122686814431784722623E-02
private const val F3 = 4.46428561421059750978517350006940E-02
private const val F4 = 3.03821268582119319911193410625235E-02
private const val F5 = 2.23551211026525610742786300334557E-02
private const val F6 = 1.81382903404565056280372531963613E-02
private const val R0 = 9.99999999859990725855365213134618E-01
private const val R1 = 4.99999999495955425917856814202739E-01
private const val R2 = 3.75017500867345182581453026130850E-01
private const val R3 = 3.12523626554518656309172508769531E-01
