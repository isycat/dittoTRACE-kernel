package dittotrace.geometry

import dittotrace.maths.nearestEven
import kotlin.math.abs
import kotlin.math.sqrt

/** The squared distance from [p] to the endless line through [a] and [b]. */
internal fun squaredLineDistance(p: Point, a: Point, b: Point): Double {
    val c = b.x.toDouble() - a.x
    val d = b.y.toDouble() - a.y
    if (c == 0.0 && d == 0.0) return 0.0
    val cross = (p.x.toDouble() - a.x) * d - c * (p.y.toDouble() - a.y)
    return cross * cross / (c * c + d * d)
}

/** Whether two segments cross inside both. */
internal fun properlyCross(a: Point, b: Point, c: Point, d: Point): Boolean {
    val dy1 = b.y.toDouble() - a.y
    val dx1 = b.x.toDouble() - a.x
    val dy2 = d.y.toDouble() - c.y
    val dx2 = d.x.toDouble() - c.x
    val cross = dy1 * dx2 - dy2 * dx1
    if (cross == 0.0) return false
    fun isWithin(t: Double) = if (cross > 0) t > 0 && t < cross else t < 0 && t > cross
    val acX = a.x.toDouble() - c.x
    val acY = a.y.toDouble() - c.y
    return isWithin(acX * dy2 - acY * dx2) && isWithin(acX * dy1 - acY * dx1)
}

/**
 * Where the lines of two segments cross, held to the first segment, or null for parallel ones. An end of a segment that is
 * half a unit from the other's line is taken in place of a rounded crossing right beside it.
 */
internal fun crossingPoint(a1: Point, b1: Point, a2: Point, b2: Point): Point? {
    // Both are worked out from their lower end, so that a shared edge rounds the same whichever way it goes.
    fun isTurned(a: Point, b: Point) = b.y > a.y || (b.y == a.y && b.x < a.x)
    val a = if (isTurned(a1, b1)) b1 else a1
    val b = if (isTurned(a1, b1)) a1 else b1
    val c = if (isTurned(a2, b2)) b2 else a2
    val d = if (isTurned(a2, b2)) a2 else b2
    val dx1 = b.x.toDouble() - a.x
    val dy1 = b.y.toDouble() - a.y
    val dx2 = d.x.toDouble() - c.x
    val dy2 = d.y.toDouble() - c.y
    val determinant = dy1 * dx2 - dy2 * dx1
    if (determinant == 0.0) return null
    val t = ((a.x.toDouble() - c.x) * dy2 - (a.y.toDouble() - c.y) * dx2) / determinant
    return when {
        t <= 0.0 -> a
        t >= 1.0 -> b
        else -> snapped(Point((a.x + t * dx1).nearestEven().toInt(), (a.y + t * dy1).nearestEven().toInt()), a, b, c, d)
    }
}

/** The end of the segments a-b and c-d that is right beside their rounded crossing [at] and near the other's line, or [at]. */
private fun snapped(at: Point, a: Point, b: Point, c: Point, d: Point): Point {
    val dx1 = b.x.toDouble() - a.x
    val dy1 = b.y.toDouble() - a.y
    val dx2 = d.x.toDouble() - c.x
    val dy2 = d.y.toDouble() - c.y
    val length1 = sqrt(dx1 * dx1 + dy1 * dy1)
    val length2 = sqrt(dx2 * dx2 + dy2 * dy2)
    if (length1 < LEAST_TO_SNAP || length2 < LEAST_TO_SNAP) return at
    var nearest = at
    var nearestDistance = 3L
    fun offer(end: Point, from: Point, dx: Double, dy: Double, length: Double) {
        val offX = abs(end.x.toLong() - at.x)
        val offY = abs(end.y.toLong() - at.y)
        if (offX > 1 || offY > 1 || offX + offY >= nearestDistance) return
        if (abs(dx * (end.y.toDouble() - from.y) - dy * (end.x.toDouble() - from.x)) > length / 2) return
        nearest = end
        nearestDistance = offX + offY
    }
    offer(a, c, dx2, dy2, length2)
    offer(b, c, dx2, dy2, length2)
    offer(c, a, dx1, dy1, length1)
    offer(d, a, dx1, dy1, length1)
    return nearest
}

private const val LEAST_TO_SNAP = 8.0
