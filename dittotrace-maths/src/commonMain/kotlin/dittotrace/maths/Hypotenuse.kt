package dittotrace.maths

import kotlin.math.abs
import kotlin.math.sqrt

/** √(x² + y²) to within one unit in the last place, as glibc computes it, with no overflow on the way. */
fun hypot(x: Double, y: Double): Double {
    val ax = maxOf(abs(x), abs(y))
    val ay = minOf(abs(x), abs(y))
    return when {
        x.isInfinite() || y.isInfinite() -> Double.POSITIVE_INFINITY
        x.isNaN() || y.isNaN() -> Double.NaN
        ay <= ax * NEGLIGIBLE -> ax + ay
        ax > LARGEST_SQUARED -> corrected(ax * SCALE, ay * SCALE) / SCALE
        ay < SMALLEST_SQUARED -> corrected(ax / SCALE, ay / SCALE) * SCALE
        else -> corrected(ax, ay)
    }
}

/** The square root with one step that takes back its error; [ax] is not below [ay]. */
private fun corrected(ax: Double, ay: Double): Double {
    val h = sqrt(ax * ax + ay * ay)
    val t1: Double
    val t2: Double
    if (h <= 2.0 * ay) {
        val delta = h - ay
        t1 = ax * (2.0 * delta - ax)
        t2 = (delta - 2.0 * (ax - ay)) * delta
    } else {
        val delta = h - ax
        t1 = 2.0 * delta * (ax - 2.0 * ay)
        t2 = (FOUR * delta - ay) * ay + delta * delta
    }
    return h - (t1 + t2) / (2.0 * h)
}

private const val FOUR = 4.0

/** 2^-54. */
private const val NEGLIGIBLE = 5.551115123125783e-17

/** 2^511. */
private const val LARGEST_SQUARED = 6.703903964971299e+153

/** 2^-459. */
private const val SMALLEST_SQUARED = 6.717876107567089e-139

/** 2^-600. */
private const val SCALE = 2.409919865102884e-181
