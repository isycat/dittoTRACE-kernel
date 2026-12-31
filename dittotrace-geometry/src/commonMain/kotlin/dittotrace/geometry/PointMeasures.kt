package dittotrace.geometry

import dittotrace.maths.rescale
import dittotrace.maths.rounded
import kotlin.math.abs
import kotlin.math.sqrt

fun Point.distanceTo(other: Point): Double = RealPoint(other.x.toDouble() - x, other.y.toDouble() - y).length

fun Point.squaredDistanceTo(other: Point): Long {
    val dx = x.toLong() - other.x
    val dy = y.toLong() - other.y
    return dx * dx + dy * dy
}

/** The offset in this direction with the length [newLength], rounded; one below zero turns it round. */
fun Point.resized(newLength: Int): Point {
    if (x == 0 && y == 0) return Point.ZERO
    val newX: Double
    val newY: Double
    if (abs(x) == abs(y)) {
        newX = abs(newLength) * HALF_ROOT
        newY = newX
    } else {
        val xSquared = x.toLong() * x
        val ySquared = y.toLong() * y
        val squared = newLength.toLong() * newLength
        newX = sqrt(rescale(squared, xSquared, xSquared + ySquared).toDouble())
        newY = sqrt(rescale(squared, ySquared, xSquared + ySquared).toDouble())
    }
    val sign = if (newLength > 0) 1 else -1
    return if (newLength == 0) {
        Point.ZERO
    } else {
        Point(
            newX.rounded() * if (x < 0) -sign else sign,
            newY.rounded() * if (y < 0) -sign else sign,
        )
    }
}

fun Point.toReal(): RealPoint = RealPoint(x.toDouble(), y.toDouble())

fun RealPoint.distanceTo(other: RealPoint): Double = (other - this).length

fun RealPoint.squaredDistanceTo(other: RealPoint): Double = (this - other).squaredLength

/** The offset in this direction with the length [newLength]; one below zero turns it round. */
fun RealPoint.resized(newLength: Double): RealPoint {
    if (x == 0.0 && y == 0.0) return RealPoint.ZERO
    val newX: Double
    val newY: Double
    if (abs(x) == abs(y)) {
        newX = abs(newLength) * HALF_ROOT
        newY = newX
    } else {
        val xSquared = x * x
        val ySquared = y * y
        val squared = newLength * newLength
        newX = sqrt(squared * xSquared / (xSquared + ySquared))
        newY = sqrt(squared * ySquared / (xSquared + ySquared))
    }
    val sign = when {
        newLength < 0 -> -1.0
        newLength > 0 -> 1.0
        else -> 0.0
    }
    return RealPoint((if (x < 0) -newX else newX) * sign, (if (y < 0) -newY else newY) * sign)
}

fun RealPoint.rounded(): Point = Point(x.rounded(), y.rounded())
