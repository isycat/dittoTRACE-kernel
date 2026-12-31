package dittotrace.geometry

import dittotrace.maths.acos
import dittotrace.maths.cos
import dittotrace.maths.rounded
import kotlin.math.PI
import kotlin.math.abs

/** On which side of a curve the straight lines that stand in for it may be off. */
enum class ErrorSide {
    OUTSIDE,
    INSIDE,

    /** Like [OUTSIDE], but circles and round corners keep their size: the ends of the straight lines are on the curve. */
    OUTSIDE_IN_SIZE,
    ;

    val isOutside: Boolean get() = this != INSIDE

    val opposite: ErrorSide get() = if (isOutside) INSIDE else OUTSIDE
}

/** How many straight lines stand in for an arc so that none is more than [error] off: at least two. */
fun arcSegmentCount(radius: Int, error: Int, angle: Angle): Int {
    val relative = maxOf(1, error).toDouble() / maxOf(1, radius)
    val step = minOf(FULL_TURN / LEAST_CIRCLE_SEGMENTS, HALF_TURN / PI * acos(maxOf(-1.0, 1.0 - relative)) * 2)
    return maxOf((abs(angle.degrees) / step).rounded(), 2)
}

/** How far the corners of a polygon of [segments] sides are outside the circle that its sides touch. */
fun cornerOvershoot(radius: Int, segments: Int): Int {
    val alpha = PI / if (segments <= 2) LEAST_POLYGON else segments
    return abs(radius * (1 - 1 / cos(alpha))).rounded()
}

/** The nearest offset along an axis or a diagonal; only a diagonal with [diagonalOnly]. */
fun Point.snapped45(diagonalOnly: Boolean = false): Point {
    val width = abs(x)
    val height = abs(y)
    fun like(size: Int, sign: Int) = if (sign < 0) -abs(size) else abs(size)
    return when {
        !diagonalOnly && width > height * 2L -> Point(x, 0)
        !diagonalOnly && height > width * 2L -> Point(0, y)
        width > height -> Point(x, like(x, y))
        else -> Point(like(y, x), y)
    }
}

/** The nearest offset along an axis. */
fun Point.snapped90(): Point = if (abs(x) >= abs(y)) Point(x, 0) else Point(0, y)

/** This place held [padding] short of the ends of the range. */
fun RealPoint.clamped(padding: Int = 1): Point {
    val limit = Int.MAX_VALUE.toDouble() - padding
    return Point(x.coerceIn(-limit, limit).rounded(), y.coerceIn(-limit, limit).rounded())
}

private const val LEAST_CIRCLE_SEGMENTS = 8
private const val LEAST_POLYGON = 3
