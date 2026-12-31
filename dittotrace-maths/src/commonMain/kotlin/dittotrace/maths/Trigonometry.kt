package dittotrace.maths

import kotlin.math.abs
import kotlin.math.withSign

/**
 * The sine glibc computes, to 0.55 units in the last place. KiCad rounds it to whole coordinates, so every target uses
 * this one in place of its platform's own.
 */
fun sin(x: Double): Double {
    val k = magnitudeWord(x)
    return when {
        k < SINE_IS_X -> x
        k < SMALL_ANGLE -> sineNear(x, 0.0)
        k < THREE_EIGHTHS_TURN -> cosineNear(HALF_PI - abs(x), HALF_PI_REST).withSign(x)
        k < LARGE_ANGLE -> reduced(x, 0)
        k < NOT_FINITE -> reducedFromLarge(x, 0)
        else -> Double.NaN
    }
}

/** The cosine glibc computes: see [sin]. */
fun cos(x: Double): Double {
    val k = magnitudeWord(x)
    return when {
        k < COSINE_IS_ONE -> 1.0

        k < SMALL_ANGLE -> cosineNear(x, 0.0)

        k < THREE_EIGHTHS_TURN -> {
            val y = HALF_PI - abs(x)
            val a = y + HALF_PI_REST
            sineNear(a, (y - a) + HALF_PI_REST)
        }

        k < LARGE_ANGLE -> reduced(x, 1)

        k < NOT_FINITE -> reducedFromLarge(x, 1)

        else -> Double.NaN
    }
}

/** The high word of [x] without its sign: its exponent and leading bits, ordered as magnitudes are. */
internal fun magnitudeWord(x: Double): Int = highWord(x) and Int.MAX_VALUE

internal fun highWord(x: Double): Int = (x.toRawBits() ushr WORD_BITS).toInt()

/** cos([x0] + [dx0]), for a magnitude up to about 0.86. */
private fun cosineNear(x0: Double, dx0: Double): Double {
    val dx = if (x0 < 0) -dx0 else dx0
    val u = TABLE_ROUNDER + abs(x0)
    val x = abs(x0) - (u - TABLE_ROUNDER) + dx
    val xx = x * x
    val s = x + x * xx * (SN3 + xx * SN5)
    val c = xx * (CS2 + xx * (CS4 + xx * CS6))
    val at = u.toRawBits().toInt() shl 2
    val sn = SINE_TABLE[at]
    val cs = SINE_TABLE[at + 2]
    val csRest = SINE_TABLE[at + 3]
    return cs + ((csRest - s * SINE_TABLE[at + 1] - cs * c) - sn * s)
}

/** sin([x0] + [dx0]), for a magnitude up to about 0.86. */
private fun sineNear(x0: Double, dx0: Double): Double {
    if (abs(x0) < TAYLOR_LIMIT) {
        val xx = x0 * x0
        val series = (((S5 * xx + S4) * xx + S3) * xx + S2) * xx + S1
        return x0 + ((series * x0 - HALF * dx0) * xx + dx0)
    }
    val dx = if (x0 <= 0) -dx0 else dx0
    val u = TABLE_ROUNDER + abs(x0)
    val x = abs(x0) - (u - TABLE_ROUNDER)
    val xx = x * x
    val s = x + (dx + x * xx * (SN3 + xx * SN5))
    val c = x * dx + xx * (CS2 + xx * (CS4 + xx * CS6))
    val at = u.toRawBits().toInt() shl 2
    val sn = SINE_TABLE[at]
    val cor = (SINE_TABLE[at + 1] + s * SINE_TABLE[at + 3] - sn * c) + SINE_TABLE[at + 2] * s
    return (sn + cor).withSign(x0)
}

/** The sine of a + da turned on by [quarter] quarter turns. */
private fun inQuarter(a: Double, da: Double, quarter: Int): Double {
    val value = if (quarter and 1 != 0) cosineNear(a, da) else sineNear(a, da)
    return if (quarter and 2 != 0) -value else value
}

/** The sine of [x], up to 105414350, turned on by [quarters]. */
private fun reduced(x: Double, quarters: Int): Double {
    val t = x * TWO_OVER_PI + TO_INTEGER
    val xn = t - TO_INTEGER
    val y = (x - xn * HALF_PI_1) - xn * HALF_PI_2
    val t1 = xn * HALF_PI_3
    val t2 = y - t1
    val t3 = xn * HALF_PI_4
    val b = t2 - t3
    val db = ((y - t2) - t1) + ((t2 - b) - t3)
    return inQuarter(b, db, (t.toRawBits().toInt() and QUARTERS) + quarters)
}

private fun reducedFromLarge(x: Double, quarters: Int): Double {
    val reduction = LargeAngle(x)
    return inQuarter(reduction.angle, reduction.rest, reduction.quarter + quarters)
}

/** The tangent glibc computes: see [sin]. */
fun tan(x: Double): Double {
    val w = abs(x)
    return when {
        !x.isFinite() -> Double.NaN

        w <= TANGENT_IS_X -> x

        w <= TANGENT_SERIES_LIMIT -> {
            val x2 = x * x
            x + tangentSeries(x2) * (x * x2)
        }

        w <= TANGENT_TABLE_LIMIT -> tangentFromTable(w, 0.0, 0).let { if (x < 0) -it else it }

        w <= TANGENT_MIDDLE -> {
            val t = x * TWO_OVER_PI + TO_INTEGER
            val xn = t - TO_INTEGER
            val t1 = (x - xn * HALF_PI_1) - xn * HALF_PI_2
            val da = xn * TANGENT_PI_3
            val a = t1 - da
            tangentReduced(a, (t1 - a) - da, t.toRawBits().toInt() and 1)
        }

        w <= TANGENT_LARGE -> {
            val t = x * TWO_OVER_PI + TO_INTEGER
            val xn = t - TO_INTEGER
            val t1 = (x - xn * HALF_PI_1) - xn * HALF_PI_2
            val d3 = xn * HALF_PI_3
            val high = t1 - d3
            val d4 = xn * HALF_PI_4
            val a = high - d4
            val da = ((high - a) - d4) + ((t1 - high) - d3)
            val sum = a + da
            tangentReduced(sum, sumRest(a, da, sum), t.toRawBits().toInt() and 1)
        }

        else -> {
            val reduction = LargeAngle(x)
            val sum = reduction.angle + reduction.rest
            tangentReduced(sum, sumRest(reduction.angle, reduction.rest, sum), reduction.quarter and 1)
        }
    }
}

private fun tangentSeries(x2: Double): Double = T3 + x2 * (T5 + x2 * (T7 + x2 * (T9 + x2 * T11)))

/** tan(a + da), or its negative inverse where [odd] is 1, within an eighth of a turn. */
private fun tangentReduced(a: Double, da: Double, odd: Int): Double {
    val ya = abs(a)
    if (ya > TANGENT_SERIES_LIMIT) {
        val value = tangentFromTable(ya, if (a < 0.0) -da else da, odd)
        return if ((a < 0.0) != (odd != 0)) -value else value
    }
    val a2 = a * a
    val t2 = da + a * a2 * tangentSeries(a2)
    if (odd == 0) return a + t2
    val b = a + t2
    val db = sumRest(a, t2, b)
    val c = 1.0 / b
    val u = c * b
    val dc = (((1.0 - u) - productRest(c, b, u)) - c * db) / b
    return -(c + dc)
}

/** The tangent of [ya] + [rest], or its inverse where [odd] is 1, from the table; both are above zero. */
private fun tangentFromTable(ya: Double, rest: Double, odd: Int): Double {
    val i = (TANGENT_INDEX_OFFSET + STEPS_PER_UNIT * ya).toInt() * TANGENT_ROW
    val z = (ya - TANGENT_TABLE[i]) + rest
    val z2 = z * z
    val pz = z + z * z2 * (E0 + z2 * E1)
    val fi = TANGENT_TABLE[i + 1]
    val gi = TANGENT_TABLE[i + 2]
    return if (odd != 0) gi - pz * (fi + gi) / (fi + pz) else fi + pz * (gi + fi) / (gi - pz)
}

/** What a·b loses when it is rounded to [product], exactly, by Dekker's split. */
internal fun productRest(a: Double, b: Double, product: Double): Double {
    val p = SPLITTER * a
    val ha = (a - p) + p
    val ta = a - ha
    val q = SPLITTER * b
    val hb = (b - q) + q
    val tb = b - hb
    return (((ha * hb - product) + ha * tb) + ta * hb) + ta * tb
}

/** What a + b loses when it is rounded to [sum], exactly. */
internal fun sumRest(a: Double, b: Double, sum: Double): Double = if (abs(a) > abs(b)) (a - sum) + b else (b - sum) + a

/** An angle past 105414350 brought within an eighth of a turn of zero, [quarter] quarter turns away: [angle] + [rest]. */
private class LargeAngle(value: Double) {
    val angle: Double
    val rest: Double
    val quarter: Int

    init {
        val scaled = value * SCALE_DOWN
        val split = scaled * SPLITTER
        val high = split - (split - scaled)
        val first = TurnPart(high)
        val second = TurnPart(scaled - high)
        var sum = first.whole + second.whole
        var b = first.part + second.part
        val bb = if (abs(first.part) > abs(second.part)) (first.part - b) + second.part else (second.part - b) + first.part
        if (b > HALF) {
            b -= 1.0
            sum += 1.0
        } else if (b < -HALF) {
            b += 1.0
            sum -= 1.0
        }
        val s = b + (bb + first.rest + second.rest)
        val t = ((b - s) + bb) + (first.rest + second.rest)
        val c = s * SPLITTER
        val t1 = c - (c - s)
        val t2 = s - t1
        val d = s * HALF_PI
        val dd = (((t1 * HALF_PI_1 - d) + t1 * HALF_PI_2_SHORT) + t2 * HALF_PI_1) +
            (t2 * HALF_PI_2_SHORT + s * HALF_PI_REST + t * HALF_PI)
        angle = d + dd
        rest = (d - angle) + dd
        quarter = sum.toInt() and QUARTERS
    }
}

/** The quarter turns in [x], scaled down: [whole], modulo 4, and what is left, [part] + [rest]. */
private class TurnPart(x: Double) {
    val whole: Double
    val part: Double
    val rest: Double

    init {
        val digit = ((((highWord(x) ushr EXPONENT_SHIFT) and EXPONENT_MASK) - FIRST_EXPONENT) / DIGIT_BITS).coerceAtLeast(0)
        var scale = Double.fromBits((SCALE_UP_WORD - ((digit * DIGIT_BITS) shl EXPONENT_SHIFT)).toLong() shl WORD_BITS)
        val r = DoubleArray(PRODUCTS)
        for (i in 0 until PRODUCTS) {
            r[i] = x * TWO_OVER_PI_DIGITS[digit + i] * scale
            scale *= DIGIT_SCALE
        }
        var sum = 0.0
        for (i in 0 until PRODUCTS / 2) {
            val s = (r[i] + TO_INTEGER) - TO_INTEGER
            sum += s
            r[i] -= s
        }
        var t = 0.0
        for (i in PRODUCTS - 1 downTo 0) t += r[i]
        var left = r[0] - t
        for (i in 1 until PRODUCTS) left += r[i]
        val s = (t + TO_INTEGER) - TO_INTEGER
        sum += s
        t -= s
        part = t + left
        rest = (t - part) + left
        whole = sum - ((sum + TO_FOUR) - TO_FOUR)
    }
}

internal const val WORD_BITS = 32
internal const val HALF = 0.5
internal const val HALF_PI = 1.5707963267948966
internal const val HALF_PI_REST = 6.123233995736766e-17
internal const val STEPS_PER_UNIT = 256.0

/** 2^27 + 1, which splits a double into two halves of 26 bits. */
private const val SPLITTER = 134217729.0

// High words of the magnitudes where glibc changes method.
private const val SINE_IS_X = 0x3e500000
private const val COSINE_IS_ONE = 0x3e400000
private const val SMALL_ANGLE = 0x3feb6000
private const val THREE_EIGHTHS_TURN = 0x400368fd
private const val LARGE_ANGLE = 0x419921FB
private const val NOT_FINITE = 0x7ff00000

private const val QUARTERS = 3
private const val TAYLOR_LIMIT = 0.126

/** 1.5·2^45: adding it rounds to a multiple of 1/128, whose index is then the low word. */
private const val TABLE_ROUNDER = 52776558133248.0

/** 1.5·2^52: adding it rounds to a whole number, which is then the low word. */
private const val TO_INTEGER = 6755399441055744.0

/** 1.5·2^54: adding it rounds to a multiple of 4. */
private const val TO_FOUR = 27021597764222976.0

private const val S1 = -0.16666666666666666
private const val S2 = 0.0083333333333323288
private const val S3 = -0.00019841269834414642
private const val S4 = 2.755729806860771e-06
private const val S5 = -2.5022014848318398e-08
private const val SN3 = -1.66666666666664880952546298448555E-01
private const val SN5 = 8.33333214285722277379541354343671E-03
private const val CS2 = 4.99999999999999999999950396842453E-01
private const val CS4 = -4.16666666666664434524222570944589E-02
private const val CS6 = 1.38888874007937613028114285595617E-03

// A quarter turn in parts short enough for their multiples to be exact.
private const val HALF_PI_1 = 1.5707963407039642
private const val HALF_PI_2 = -1.3909067564377153e-08
private const val HALF_PI_2_SHORT = -1.3909067675399456e-08
private const val HALF_PI_3 = -4.97899623147991e-17
private const val HALF_PI_4 = -1.9034889620193266e-25
private const val TANGENT_PI_3 = -4.9789962505147994e-17
private const val TWO_OVER_PI = 0.6366197723675814

private const val T3 = 0.3333333333333333
private const val T5 = 0.1333333333332673
private const val T7 = 0.05396825411095433
private const val T9 = 0.021869380598167253
private const val T11 = 0.008896546349534924
private const val E0 = 0.3333333333332254
private const val E1 = 0.13333354920669913
private const val TANGENT_IS_X = 1.2589993048095494e-08
private const val TANGENT_SERIES_LIMIT = 0.060799986124038696
private const val TANGENT_TABLE_LIMIT = 0.7869997024536133
private const val TANGENT_MIDDLE = 25.0
private const val TANGENT_LARGE = 1.0e8
private const val TANGENT_INDEX_OFFSET = -15.5
private const val TANGENT_ROW = 3

// The reduction of large angles: products with 2/π taken 24 bits at a time.
private const val PRODUCTS = 6
private const val DIGIT_BITS = 24
private const val FIRST_EXPONENT = 450
private const val EXPONENT_SHIFT = 20
private const val EXPONENT_MASK = 2047
private const val SCALE_UP_WORD = 0x63f00000

/** 2^-600. */
private const val SCALE_DOWN = 2.409919865102884e-181

/** 2^-24. */
private const val DIGIT_SCALE = 5.960464477539063e-08

/** 2/π in base 2^24. */
private val TWO_OVER_PI_DIGITS = doubleArrayOf(
    10680707.0, 7228996.0, 1387004.0, 2578385.0, 16069853.0, 12639074.0, 9804092.0, 4427841.0, 16666979.0, 11263675.0,
    12935607.0, 2387514.0, 4345298.0, 14681673.0, 3074569.0, 13734428.0, 16653803.0, 1880361.0, 10960616.0, 8533493.0,
    3062596.0, 8710556.0, 7349940.0, 6258241.0, 3772886.0, 3769171.0, 3798172.0, 8675211.0, 12450088.0, 3874808.0,
    9961438.0, 366607.0, 15675153.0, 9132554.0, 7151469.0, 3571407.0, 2607881.0, 12013382.0, 4155038.0, 6285869.0,
    7677882.0, 13102053.0, 15825725.0, 473591.0, 9065106.0, 15363067.0, 6271263.0, 9264392.0, 5636912.0, 4652155.0,
    7056368.0, 13614112.0, 10155062.0, 1944035.0, 9527646.0, 15080200.0, 6658437.0, 6231200.0, 6832269.0, 16767104.0,
    5075751.0, 3212806.0, 1398474.0, 7579849.0, 6349435.0, 12618859.0, 4703257.0, 12806093.0, 14477321.0, 2786137.0,
    12875403.0, 9837734.0, 14528324.0, 13719321.0, 343717.0,
)
