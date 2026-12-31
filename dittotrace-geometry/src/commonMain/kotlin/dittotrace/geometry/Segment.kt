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
        if (crossing.kind == Crossing.IN_LINE) return if (endless) middleOf(other) else overlap(other, ignoreEnds)
        val isMissed = !endless && (!crossing.isInside || (ignoreEnds && crossing.isAtEnds))
        if (crossing.kind == Crossing.NONE || isMissed) return null
        val x = other.a.x + rescale(crossing.mine, crossing.dx, crossing.determinant)
        val y = other.a.y + rescale(crossing.mine, crossing.dy, crossing.determinant)
        return if (x == x.toInt().toLong() && y == y.toInt().toLong()) Point(x.toInt(), y.toInt()) else null
    }

    /** A point of the endless line that both are on. */
    private fun middleOf(other: Segment): Point = when {
        other.isPoint -> other.a
        isPoint -> a
        else -> (a + other.a) / 2
    }

    /** The middle of what two segments on one line share, or null where they share nothing. */
    private fun overlap(other: Segment, ignoreEnds: Boolean): Point? = if (abs(b.x.toLong() - a.x) >= abs(b.y.toLong() - a.y)) {
        overlapAlongX(other, ignoreEnds)
    } else {
        swapped().overlapAlongX(other.swapped(), ignoreEnds)?.let { Point(it.y, it.x) }
    }

    private fun swapped() = Segment(a.y, a.x, b.y, b.x)

    private fun overlapAlongX(other: Segment, ignoreEnds: Boolean): Point? {
        val start = maxOf(minOf(a.x, b.x), minOf(other.a.x, other.b.x))
        val end = minOf(maxOf(a.x, b.x), maxOf(other.a.x, other.b.x))
        val isAtEnds = start == end && (start == a.x || start == b.x) && (start == other.a.x || start == other.b.x)
        if (start > end || (ignoreEnds && isAtEnds)) return null
        val along = (start + end) / 2
        return Point(along, if (b.x != a.x) a.y + rescale(along - a.x, b.y - a.y, b.x - a.x) else a.y)
    }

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

    override fun toString(): String = "$a-$b"
}

/** Asks [test] of the squared distances, signed by side, from the ends of the shorter segment to the longer's line. */
internal inline fun Segment.lineGaps(other: Segment, test: (Long, Long) -> Boolean): Boolean {
    val swap = squaredLength < other.squaredLength
    val long = if (swap) other else this
    val short = if (swap) this else other
    if (long.isPoint) return false
    val line = LineCoefficients(long)
    return test(line.signedSquaredDistance(short.a), line.signedSquaredDistance(short.b))
}

/** The line through a segment as p·x + q·y + r = 0. */
internal class LineCoefficients(segment: Segment) {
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
                MEETING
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
        const val MEETING = 2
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
    val isOutside = top - p.y > distance || p.y - bottom > distance || left - p.x > distance || p.x - right > distance
    return when {
        isOutside -> false
        start.x == end.x && p.y > top && p.y < bottom -> abs(start.x - p.x) <= distance
        start.y == end.y && p.x > left && p.x < right -> abs(start.y - p.y) <= distance
        else -> Segment(start, end).squaredDistanceTo(p) < (distance + 1L) * (distance + 1L)
    }
}

/** The product of two offsets with parts this small fits in 63 bits. */
private fun fitsCross(x: Long, y: Long): Boolean = x in -CROSS_REACH..CROSS_REACH && y in -CROSS_REACH..CROSS_REACH

private const val CROSS_REACH = 2147483647L
