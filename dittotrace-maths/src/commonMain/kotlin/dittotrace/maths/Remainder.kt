package dittotrace.maths

import kotlin.math.abs
import kotlin.math.withSign

/** What is left of [x] after the nearest whole number of times [y], the even one of two as near, exact: at most half of [y] either way. */
fun remainderNearZero(x: Double, y: Double): Double {
    val whole = abs(y)
    if (whole > Double.MAX_VALUE / 2) return if (abs(x) > whole / 2) x - whole.withSign(x) else x
    var left = abs(x).rem(2 * whole)
    if (left + left > whole) {
        left -= whole
        if (left + left >= whole) left -= whole
    }
    return if (x < 0 || 1 / x < 0) -left else left
}
