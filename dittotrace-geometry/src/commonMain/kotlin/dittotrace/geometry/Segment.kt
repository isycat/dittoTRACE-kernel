package dittotrace.geometry

import dittotrace.maths.rescale
import dittotrace.maths.rounded
import dittotrace.maths.roundedToLong
import dittotrace.maths.squareRootFloor
import kotlin.math.abs

/** What a question about a collision or the nearest points also finds, for a caller that asks for it. */
class Contact {
    /** How far apart the two things are; 0 where they meet. */
    var distance: Int = 0

    /** Where they meet, or the nearest point of the thing that was asked. */
    var at: Point = Point.ZERO
}

/** The nearest pair of points of two things, for a caller that asks for it. */
class NearestPair {
    var first: Point = Point.ZERO
    var second: Point = Point.ZERO
    var squaredDistance: Long = Long.MAX_VALUE

    internal fun set(first: Point, second: Point, squaredDistance: Long) {
        this.first = first
        this.second = second
        this.squaredDistance = squaredDistance
    }

    /** Keeps the pair where it is nearer than the one held. */
    internal fun offer(first: Point, second: Point, squaredDistance: Long = first.squaredDistanceTo(second)) {
        if (squaredDistance < this.squaredDistance) set(first, second, squaredDistance)
    }

    internal fun swap() {
        first = second.also { second = first }
    }
}

/** A straight line between two points, or, where a question says so, the endless line through them. */
data class Segment(val a: Point, val b: Point) : Curve {
    constructor(ax: Int, ay: Int, bx: Int, by: Int) : this(Point(ax, ay), Point(bx, by))

    val length: Int get() = (a - b).length
    val squaredLength: Long get() = (a - b).squaredLength
    val center: Point get() = a + (b - a) / 2
    val isPoint: Boolean get() = a == b
    val reversed: Segment get() = Segment(b, a)

    /** Which side of the line [p] is on: 1, -1, or 0 on it. */
    fun side(p: Point): Int = (b - a).cross(p - a).compareTo(0L)

    /** How far along the line [p] is, times the squared length. */
    fun position(p: Point): Long = (b - a).dot(p - a)

    fun angleTo(other: Segment): Angle {
        val mine = Angle.of(a - b).normalized180()
        val its = Angle.of(other.a - other.b).normalized180()
        return abs((mine - its).normalized180())
    }

    fun nearestPoint(p: Point): Point {
        val dx = b.x.toLong() - a.x
        val dy = b.y.toLong() - a.y
        val squared = dx * dx + dy * dy
        if (squared == 0L) return a
        val t = dx * (p.x.toLong() - a.x) + dy * (p.y.toLong() - a.y)
        return when {
            t < 0 -> a
            t > squared -> b
            else -> Point.clamped(a.x + rescale(t, dx, squared), a.y + rescale(t, dy, squared))
        }
    }

    fun nearestPoint(other: Segment): Point = nearestPoints(other).first

    /** The nearest pair of points, the first on this segment. Where the segments cross, both are the crossing. */
    fun nearestPoints(other: Segment, into: NearestPair = NearestPair()): NearestPair {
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

    fun squaredDistanceTo(other: Segment): Long {
        // The crossing test cannot tell a point from a line through it.
        if (isPoint) return other.squaredDistanceTo(a)
        if (other.isPoint) return squaredDistanceTo(other.a)
        if (crosses(other)) return 0
        return minOf(
            minOf((other.nearestPoint(a) - a).squaredLength, (other.nearestPoint(b) - b).squaredLength),
            minOf((nearestPoint(other.a) - other.a).squaredLength, (nearestPoint(other.b) - other.b).squaredLength),
        )
    }

    fun distanceTo(other: Segment): Int = squareRootFloor(squaredDistanceTo(other)).toInt()

    fun squaredDistanceTo(p: Point): Long {
        val abX = b.x.toLong() - a.x
        val abY = b.y.toLong() - a.y
        val apX = p.x.toLong() - a.x
        val apY = p.y.toLong() - a.y
        val e = apX * abX + apY * abY
        if (e <= 0) return apX * apX + apY * apY
        val f = abX * abX + abY * abY
        if (e >= f) {
            val bpX = p.x.toLong() - b.x
            val bpY = p.y.toLong() - b.y
            return bpX * bpX + bpY * bpY
        }
        val cross = if (fitsCross(abX, abY) && fitsCross(apX, apY)) {
            (abX * apY - abY * apX).toDouble()
        } else {
            wideCross(abX, abY, apX, apY).toDouble()
        }
        val squared = cross * cross / f.toDouble()
        return if (!(squared >= 0) || squared > Long.MAX_VALUE.toDouble()) 0 else squared.roundedToLong()
    }

    fun distanceTo(p: Point): Int = squareRootFloor(squaredDistanceTo(p)).toInt()

    /** Whether the segments touch or cross. */
    fun crosses(other: Segment): Boolean {
        val crossing = Crossing(this, other, endless = false)
        return when (crossing.kind) {
            Crossing.NONE -> false
            Crossing.IN_LINE -> overlap(other, ignoreEnds = false) != null
            else -> crossing.isInside
        }
    }

    /**
     * Where the segments cross, or for [endless] ones the lines through them. With [ignoreEnds], segments that only
     * share an end do not cross. Where they lie on one line it is the middle of what they share.
     */
    fun crossing(other: Segment, ignoreEnds: Boolean = false, endless: Boolean = false): Point? {
        val crossing = Crossing(this, other, endless)
        if (crossing.kind == Crossing.NONE) return null
        if (crossing.kind == Crossing.IN_LINE) {
            return when {
                !endless -> overlap(other, ignoreEnds)
                other.isPoint -> other.a
                isPoint -> a
                else -> (a + other.a) / 2
            }
        }
        if (!endless && (!crossing.isInside || (ignoreEnds && crossing.isAtEnds))) return null
        val x = other.a.x + rescale(crossing.mine, crossing.dx, crossing.determinant)
        val y = other.a.y + rescale(crossing.mine, crossing.dy, crossing.determinant)
        return if (x == x.toInt().toLong() && y == y.toInt().toLong()) Point(x.toInt(), y.toInt()) else null
    }

    fun lineCrossing(other: Segment): Point? = crossing(other, endless = true)

    /** The middle of what two segments on one line share, or null where they share nothing. */
    private fun overlap(other: Segment, ignoreEnds: Boolean): Point? {
        val alongX = abs(b.x.toLong() - a.x) >= abs(b.y.toLong() - a.y)
        val from = if (alongX) a.x else a.y
        val to = if (alongX) b.x else b.y
        val otherFrom = if (alongX) other.a.x else other.a.y
        val otherTo = if (alongX) other.b.x else other.b.y
        val start = maxOf(minOf(from, to), minOf(otherFrom, otherTo))
        val end = minOf(maxOf(from, to), maxOf(otherFrom, otherTo))
        if (start > end) return null
        if (ignoreEnds && start == end && (start == from || start == to) && (start == otherFrom || start == otherTo)) return null
        val along = (start + end) / 2
        val across = if (alongX) a.y else a.x
        val acrossTo = if (alongX) b.y else b.x
        val rest = if (to != from) across + rescale(along - from, acrossTo - across, to - from) else across
        return if (alongX) Point(along, rest) else Point(rest, along)
    }

    /** Where this segment meets the line y = [slope]·x + [offset]. */
    fun crossingWithLine(slope: Double, offset: Double): Point? {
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

    fun perpendicularThrough(p: Point): Segment = Segment(p, (b - a).perpendicular + p)

    fun parallelThrough(p: Point): Segment = Segment(p, b - a + p)

    /** Whether the segments touch or are closer than [clearance]; [contact] then holds how close. */
    fun collides(other: Segment, clearance: Int, contact: Contact? = null): Boolean {
        if (clearance < 0) {
            contact?.distance = 0
            return false
        }
        val squared = squaredGapTo(other)
        contact?.distance = squareRootFloor(squared).toInt()
        // Points are compared by their rounded distance, and longer segments by the exact one.
        if (isPoint || other.isPoint) return squared == 0L || squareRootFloor(squared) < clearance
        return squared == 0L || squared < clearance.toLong() * clearance
    }

    /** The squared distance from the ends of each segment to the other, which keeps more places than the nearest points do. */
    private fun squaredGapTo(other: Segment): Long = when {
        isPoint -> other.squaredDistanceTo(a)
        other.isPoint -> squaredDistanceTo(other.a)
        crosses(other) -> 0
        else -> minOf(
            minOf(squaredDistanceTo(other.a), squaredDistanceTo(other.b)),
            minOf(other.squaredDistanceTo(a), other.squaredDistanceTo(b)),
        )
    }

    fun contains(p: Point, squaredTolerance: Int = CONTAINS_TOLERANCE): Boolean = squaredDistanceTo(p) <= squaredTolerance

    fun contains(other: Segment): Boolean = if (other.isPoint) {
        contains(other.a)
    } else {
        isInLineWith(other) && contains(other.a) && contains(other.b)
    }

    /** [p] mirrored in the line. */
    fun reflect(p: Point): Point {
        val d = b - a
        val squared = d.dot(d)
        if (squared == 0L) return p
        val t = d.dot(p - a)
        return Point.clamped(
            2 * (a.x + rescale(t, d.x.toLong(), squared)) - p.x,
            2 * (a.y + rescale(t, d.y.toLong(), squared)) - p.y,
        )
    }

    /** The point of the endless line nearest to [p]. */
    fun lineProjection(p: Point): Point {
        val d = b - a
        val squared = d.dot(d)
        if (squared == 0L) return a
        val t = d.dot(p - a)
        return Point.clamped(a.x + rescale(t, d.x.toLong(), squared), a.y + rescale(t, d.y.toLong(), squared))
    }

    /** The distance from [p] to the endless line. */
    fun lineDistance(p: Point): Int = abs(signedLineDistance(p))

    /** [lineDistance], below zero on one side of the line. */
    fun signedLineDistance(p: Point): Int {
        if (isPoint) return 0
        val squared = LineCoefficients(this).signedSquaredDistance(p)
        val distance = squareRootFloor(abs(squared)).toInt()
        return if (squared < 0) -distance else distance
    }

    /** Whether both ends of [other] are on this line, to within rounding. */
    fun isInLineWith(other: Segment): Boolean {
        val line = LineCoefficients(this)
        return abs(line.at(other.a)) <= 1 && abs(line.at(other.b)) <= 1
    }

    fun isNearlyInLineWith(other: Segment, tolerance: Int = 1): Boolean {
        val squared = tolerance.toLong() * tolerance
        return lineGaps(other) { first, second -> abs(first) <= squared && abs(second) <= squared }
    }

    fun isNearlyParallelTo(other: Segment, tolerance: Int = 1): Boolean =
        lineGaps(other) { first, second -> abs(first - second) <= tolerance.toLong() * tolerance }

    fun isNearlyPerpendicularTo(other: Segment): Boolean = other.isNearlyParallelTo(perpendicularThrough(a))

    /** Asks [test] of the squared distances, signed by side, from the ends of the shorter segment to the longer's line. */
    private inline fun lineGaps(other: Segment, test: (Long, Long) -> Boolean): Boolean {
        val swap = squaredLength < other.squaredLength
        val long = if (swap) other else this
        val short = if (swap) this else other
        if (long.isPoint) return false
        val line = LineCoefficients(long)
        return test(line.signedSquaredDistance(short.a), line.signedSquaredDistance(short.b))
    }

    /** Whether the segments lie on one line and share more than an end. */
    fun overlaps(other: Segment): Boolean {
        if (other.isPoint) return a != other.a && b != other.a && contains(other.a)
        return isInLineWith(other) && (contains(other.a) || contains(other.b) || other.contains(a) || other.contains(b))
    }

    fun nearlyOverlaps(other: Segment, tolerance: Int = CONTAINS_TOLERANCE): Boolean {
        if (isPoint) return other.a != a && other.b != a && other.contains(a, tolerance)
        return other.isNearlyInLineWith(this, tolerance) &&
            (other.contains(a, tolerance) || other.contains(b, tolerance) || contains(other.a, tolerance) || contains(other.b, tolerance))
    }

    override fun toString(): String = "$a-$b"
}

/** The line through a segment as p·x + q·y + r = 0. */
private class LineCoefficients(segment: Segment) {
    val p = segment.a.y.toLong() - segment.b.y
    val q = segment.b.x.toLong() - segment.a.x
    val r = -p * segment.a.x - q * segment.a.y

    fun at(point: Point): Long = p * point.x + q * point.y + r

    /** The squared distance from [point] to the line, below zero on one side of it. */
    fun signedSquaredDistance(point: Point): Long {
        val value = at(point)
        val squared = rescale(value, value, p * p + q * q)
        return if (value < 0) -squared else squared
    }
}

/** How two segments' lines meet: how far along each the crossing is, over [determinant]. */
private class Crossing(first: Segment, second: Segment, endless: Boolean) {
    val dx = second.b.x.toLong() - second.a.x
    val dy = second.b.y.toLong() - second.a.y
    val determinant: Long
    val mine: Long
    val its: Long
    val kind: Int

    init {
        if (!endless && !boxesMeet(first, second)) {
            determinant = 0
            mine = 0
            its = 0
            kind = NONE
        } else {
            val ex = first.b.x.toLong() - first.a.x
            val ey = first.b.y.toLong() - first.a.y
            val ox = second.a.x.toLong() - first.a.x
            val oy = second.a.y.toLong() - first.a.y
            determinant = dx * ey - dy * ex
            mine = ex * oy - ey * ox
            its = dx * oy - dy * ox
            kind = if (determinant != 0L) {
                CROSSING
            } else if (mine == 0L) {
                IN_LINE
            } else {
                NONE
            }
        }
    }

    /** Whether the crossing is on both segments. */
    val isInside: Boolean get() = if (determinant > 0) {
        mine in 0..determinant && its in 0..determinant
    } else {
        mine in determinant..0 && its in determinant..0
    }

    val isAtEnds: Boolean get() = (mine == 0L || mine == determinant) && (its == 0L || its == determinant)

    private fun boxesMeet(first: Segment, second: Segment): Boolean =
        maxOf(first.a.x, first.b.x) >= minOf(second.a.x, second.b.x) && maxOf(second.a.x, second.b.x) >= minOf(first.a.x, first.b.x) &&
            maxOf(first.a.y, first.b.y) >= minOf(second.a.y, second.b.y) && maxOf(second.a.y, second.b.y) >= minOf(first.a.y, first.b.y)

    companion object {
        const val NONE = 0
        const val IN_LINE = 1
        const val CROSSING = 2
    }
}

/** Whether [p] is on the segment, exactly. */
fun isPointOnSegment(start: Point, end: Point, p: Point): Boolean {
    val along = end - start
    val offset = p - start
    return along.cross(offset) == 0L && along.dot(offset) >= offset.dot(offset)
}

/** Whether [p] is within [distance] of the segment. */
fun hitsSegment(p: Point, start: Point, end: Point, distance: Int): Boolean {
    val left = minOf(start.x, end.x)
    val right = maxOf(start.x, end.x)
    val top = minOf(start.y, end.y)
    val bottom = maxOf(start.y, end.y)
    if (top - p.y > distance || p.y - bottom > distance || left - p.x > distance || p.x - right > distance) return false
    if (start.x == end.x && p.y > top && p.y < bottom) return abs(start.x - p.x) <= distance
    if (start.y == end.y && p.x > left && p.x < right) return abs(start.y - p.y) <= distance
    return Segment(start, end).squaredDistanceTo(p) < (distance + 1L) * (distance + 1L)
}

/** The product of two offsets with parts this small fits in 63 bits. */
private fun fitsCross(x: Long, y: Long): Boolean = x in -CROSS_REACH..CROSS_REACH && y in -CROSS_REACH..CROSS_REACH

private const val CROSS_REACH = 2147483647L
private const val CONTAINS_TOLERANCE = 3
private const val SLOPE_SCALE = 1000.0
private const val HALF_UNIT = 0.5
