package dittotrace.geometry

import dittotrace.maths.rescale
import dittotrace.maths.rounded
import dittotrace.maths.squareRootFloor
import kotlin.math.abs

private const val HALF_UNIT = 0.5
private const val SLOPE_SCALE = 1000.0

/** Where this segment meets the line y = [slope]·x + [offset]. */
fun Segment.crossingWithLine(slope: Double, offset: Double): Point? {
    val dx = b.x.toLong() - a.x
    val dy = b.y.toLong() - a.y
    if (dx == 0L) {
        val y = slope * a.x + offset
        return if (y >= minOf(a.y, b.y) && y <= maxOf(a.y, b.y)) Point(a.x, y.rounded()) else null
    }
    if (dx * (slope * SLOPE_SCALE).toLong() - dy * SLOPE_SCALE.toLong() == 0L) {
        return if (abs(a.y - (slope * a.x + offset)) < HALF_UNIT) (a + b) / 2 else null
    }
    val t = (slope * a.x + offset - a.y) / (dy - slope * dx)
    return if (t in 0.0..1.0) Point((a.x + t * dx).rounded(), (a.y + t * dy).rounded()) else null
}

fun Segment.perpendicularThrough(p: Point): Segment = Segment(p, (b - a).perpendicular + p)

fun Segment.parallelThrough(p: Point): Segment = Segment(p, b - a + p)

/** The point of the endless line nearest to [p]. */
fun Segment.lineProjection(p: Point): Point {
    val d = b - a
    val squared = d.dot(d)
    if (squared == 0L) return a
    val t = d.dot(p - a)
    return Point.clamped(a.x + rescale(t, d.x.toLong(), squared), a.y + rescale(t, d.y.toLong(), squared))
}

/** [p] mirrored in the line. */
fun Segment.reflect(p: Point): Point {
    val d = b - a
    val squared = d.dot(d)
    if (squared == 0L) return p
    val t = d.dot(p - a)
    return Point.clamped(
        2 * (a.x + rescale(t, d.x.toLong(), squared)) - p.x,
        2 * (a.y + rescale(t, d.y.toLong(), squared)) - p.y,
    )
}

/** The distance from [p] to the endless line. */
fun Segment.lineDistance(p: Point): Int = abs(signedLineDistance(p))

/** [lineDistance], below zero on one side of the line. */
fun Segment.signedLineDistance(p: Point): Int {
    if (isPoint) return 0
    val squared = LineCoefficients(this).signedSquaredDistance(p)
    val distance = squareRootFloor(abs(squared)).toInt()
    return if (squared < 0) -distance else distance
}

fun Segment.lineCrossing(other: Segment): Point? = crossing(other, endless = true)

/** How far along the line [p] is, times the squared length. */
fun Segment.position(p: Point): Long = (b - a).dot(p - a)

/** The nearest pair of points, the first on this segment. Where the segments cross, both are the crossing. */
fun Segment.nearestPoints(other: Segment, into: NearestPair = NearestPair()): NearestPair {
    val crossing = crossing(other)
    if (crossing != null) {
        into.set(crossing, crossing, 0)
        return into
    }
    val fromA = other.nearestPoint(a)
    val fromB = other.nearestPoint(b)
    val toA = nearestPoint(other.a)
    val toB = nearestPoint(other.b)
    into.set(a, fromA, (fromA - a).squaredLength)
    into.offer(b, fromB, (fromB - b).squaredLength)
    into.offer(toA, other.a, (toA - other.a).squaredLength)
    into.offer(toB, other.b, (toB - other.b).squaredLength)
    return into
}
