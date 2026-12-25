package dittotrace.geometry

import dittotrace.maths.roundedToLong
import kotlin.math.sqrt

fun Box.nearestPoint(p: Point): Point = Point(p.x.coerceIn(left, right), p.y.coerceIn(top, bottom))

/** The corner farthest from [p]. */
fun Box.farthestPoint(p: Point): Point {
    val middle = center
    return Point(if (p.x < middle.x) right else left, if (p.y < middle.y) bottom else top)
}

fun Box.squaredDistanceTo(p: Point): Long {
    val dx = maxOf(left.toLong() - p.x, p.x.toLong() - right, 0L)
    val dy = maxOf(top.toLong() - p.y, p.y.toLong() - bottom, 0L)
    return dx * dx + dy * dy
}

fun Box.squaredDistanceTo(other: Box): Long {
    val dx = maxOf(left.toLong() - other.right, other.left.toLong() - right, 0L)
    val dy = maxOf(top.toLong() - other.bottom, other.top.toLong() - bottom, 0L)
    return dx * dx + dy * dy
}

fun Box.distanceTo(p: Point): Long = sqrt(squaredDistanceTo(p).toDouble()).roundedToLong()

fun Box.distanceTo(other: Box): Long = sqrt(squaredDistanceTo(other).toDouble()).roundedToLong()

fun Box.intersectsCircle(center: Point, radius: Int): Boolean {
    if (isEmpty) return false
    val nearest = nearestPoint(center)
    val dx = center.x.toDouble() - nearest.x
    val dy = center.y.toDouble() - nearest.y
    return dx * dx + dy * dy <= radius.toDouble() * radius
}

/** Whether this box meets the line of a circle drawn [width] wide. */
fun Box.intersectsCircleEdge(center: Point, radius: Int, width: Int): Boolean {
    if (isEmpty || !intersectsCircle(center, radius + width / 2 + 1)) return false
    val farthest = farthestPoint(center)
    val dx = farthest.x.toDouble() - center.x
    val dy = farthest.y.toDouble() - center.y
    val inner = radius.toDouble() - width.toDouble() / 2
    return dx * dx + dy * dy > inner * inner
}
