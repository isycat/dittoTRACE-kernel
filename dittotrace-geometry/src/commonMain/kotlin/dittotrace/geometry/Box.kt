package dittotrace.geometry

import dittotrace.maths.clampedToInt
import dittotrace.maths.rounded
import dittotrace.maths.roundedHypotenuse
import dittotrace.maths.roundedToLong
import kotlin.math.sqrt

/** An upright rectangle, edges and corners included. [EMPTY] holds nothing, and joining it to a box changes nothing. */
class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) : Curve {
    val isEmpty: Boolean get() = left > right || top > bottom

    val width: Long get() = if (isEmpty) 0 else right.toLong() - left
    val height: Long get() = if (isEmpty) 0 else bottom.toLong() - top
    val origin: Point get() = Point(left, top)
    val end: Point get() = Point(right, bottom)
    val center: Point get() = if (isEmpty) Point.ZERO else Point((left + width / 2).toInt(), (top + height / 2).toInt())
    val largestSide: Long get() = maxOf(width, height)

    /** The area; it wraps past the range of [Long]. */
    val area: Long get() = width * height
    val diagonal: Long get() = roundedHypotenuse(width, height)
    val squaredDiagonal: Long get() = width * width + height * height

    fun contains(x: Int, y: Int): Boolean = x in left..right && y in top..bottom
    operator fun contains(point: Point): Boolean = contains(point.x, point.y)
    operator fun contains(other: Box): Boolean = !other.isEmpty && other.origin in this && other.end in this

    fun intersects(other: Box): Boolean =
        maxOf(left, other.left) <= minOf(right, other.right) && maxOf(top, other.top) <= minOf(bottom, other.bottom)

    /** What the two boxes share, or an empty box where that has no area. */
    fun intersection(other: Box): Box {
        val shared = Box(maxOf(left, other.left), maxOf(top, other.top), minOf(right, other.right), minOf(bottom, other.bottom))
        return if (shared.left < shared.right && shared.top < shared.bottom) shared else EMPTY
    }

    /** Whether any of the segment from [a] to [b] is in this box. */
    fun intersects(a: Point, b: Point): Boolean {
        if (a in this || b in this) return true
        // A line cannot enter and leave by the same side, so three sides are enough.
        val segment = Segment(a, b)
        val topRight = Point(right, top)
        val bottomLeft = Point(left, bottom)
        return !isEmpty && (
            crossesProperly(segment, origin, topRight) || crossesProperly(segment, topRight, end) ||
                crossesProperly(segment, end, bottomLeft)
            )
    }

    /** Whether this box meets [other] turned by [rotation] about its own centre. */
    fun intersects(other: Box, rotation: Angle): Boolean {
        if (isEmpty) return false
        val turn = rotation.normalized()
        if (abs(turn) < TURN_TOLERANCE || abs(turn - Angle.HALF) < TURN_TOLERANCE || abs(turn - Angle.FULL) < TURN_TOLERANCE) {
            return intersects(other)
        }
        val center = other.center
        if (abs(turn - Angle.QUARTER) < TURN_TOLERANCE || abs(turn - Angle.THREE_QUARTER) < TURN_TOLERANCE) {
            return intersects(Box(center.x, center.y, center.x, center.y).inflated((other.height / 2).toInt(), (other.width / 2).toInt()))
        }
        for (corner in corners()) {
            if ((corner - center).rotated(-turn) + center in other) return true
        }
        val w = (other.width / 2).toInt()
        val h = (other.height / 2).toInt()
        val turned = arrayOf(Point(-w, -h), Point(w, -h), Point(w, h), Point(-w, h)).map { it.rotated(turn) + center }
        return turned.any { it in this } || turned.indices.any { intersects(turned[it], turned[(it + 1) % turned.size]) }
    }

    fun intersectsCircle(center: Point, radius: Int): Boolean {
        if (isEmpty) return false
        val nearest = nearestPoint(center)
        val dx = center.x.toDouble() - nearest.x
        val dy = center.y.toDouble() - nearest.y
        return dx * dx + dy * dy <= radius.toDouble() * radius
    }

    /** Whether this box meets the line of a circle drawn [width] wide. */
    fun intersectsCircleEdge(center: Point, radius: Int, width: Int): Boolean {
        if (isEmpty || !intersectsCircle(center, radius + width / 2 + 1)) return false
        val farthest = farthestPoint(center)
        val dx = farthest.x.toDouble() - center.x
        val dy = farthest.y.toDouble() - center.y
        val inner = radius.toDouble() - width.toDouble() / 2
        return dx * dx + dy * dy > inner * inner
    }

    fun nearestPoint(p: Point): Point = Point(p.x.coerceIn(left, right), p.y.coerceIn(top, bottom))

    /** The corner farthest from [p]. */
    fun farthestPoint(p: Point): Point {
        val middle = center
        return Point(if (p.x < middle.x) right else left, if (p.y < middle.y) bottom else top)
    }

    fun squaredDistanceTo(p: Point): Long {
        val dx = maxOf(left.toLong() - p.x, p.x.toLong() - right, 0L)
        val dy = maxOf(top.toLong() - p.y, p.y.toLong() - bottom, 0L)
        return dx * dx + dy * dy
    }

    fun distanceTo(p: Point): Long = sqrt(squaredDistanceTo(p).toDouble()).roundedToLong()

    fun squaredDistanceTo(other: Box): Long {
        val dx = maxOf(left.toLong() - other.right, other.left.toLong() - right, 0L)
        val dy = maxOf(top.toLong() - other.bottom, other.top.toLong() - bottom, 0L)
        return dx * dx + dy * dy
    }

    fun distanceTo(other: Box): Long = sqrt(squaredDistanceTo(other).toDouble()).roundedToLong()

    fun moved(offset: Point): Box = if (isEmpty) this else Box(left + offset.x, top + offset.y, right + offset.x, bottom + offset.y)

    /** This box with its sides moved out, at most to the ends of the range; below zero they move in, at most to the middle. */
    fun inflated(dx: Int, dy: Int = dx): Box {
        if (isEmpty) return this
        val shutX = width < -2L * dx
        val shutY = height < -2L * dy
        val middle = center
        return Box(
            if (shutX) middle.x else (left.toLong() - dx).clampedToInt(),
            if (shutY) middle.y else (top.toLong() - dy).clampedToInt(),
            if (shutX) middle.x else (right.toLong() + dx).clampedToInt(),
            if (shutY) middle.y else (bottom.toLong() + dy).clampedToInt(),
        )
    }

    /** The smallest box that holds both. */
    fun merged(other: Box): Box = when {
        other.isEmpty -> this
        isEmpty -> other
        else -> Box(minOf(left, other.left), minOf(top, other.top), maxOf(right, other.right), maxOf(bottom, other.bottom))
    }

    fun merged(p: Point): Box =
        if (isEmpty) Box(p.x, p.y, p.x, p.y) else Box(minOf(left, p.x), minOf(top, p.y), maxOf(right, p.x), maxOf(bottom, p.y))

    /** The upright box around this one turned about [center]. */
    fun rotated(center: Point, angle: Angle): Box = corners().fold(EMPTY) { box, corner -> box.merged(corner.rotated(center, angle)) }

    fun corners(): List<Point> = listOf(origin, Point(right, top), end, Point(left, bottom))

    override fun equals(other: Any?): Boolean =
        other is Box && left == other.left && top == other.top && right == other.right && bottom == other.bottom

    override fun hashCode(): Int = (origin.packed * HASH_FACTOR + end.packed).hashCode()

    override fun toString(): String = if (isEmpty) "empty box" else "box $origin to $end"

    companion object {
        val EMPTY: Box = Box(Int.MAX_VALUE, Int.MAX_VALUE, Int.MIN_VALUE, Int.MIN_VALUE)

        /** Every place there is. */
        val EVERYTHING: Box = Box(-Int.MAX_VALUE, -Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE)

        fun ofCorners(a: Point, b: Point): Box = Box(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y))

        /** The box from [origin], sides below zero going the other way; an end past the range stops at it. */
        fun ofSize(origin: Point, width: Long, height: Long): Box = ofCorners(origin, Point.clamped(origin.x + width, origin.y + height))

        fun ofCenter(center: Point, width: Long, height: Long): Box = ofSize(
            Point.clamped(center.x - (width / 2.0).roundedToLong(), center.y - (height / 2.0).roundedToLong()),
            width,
            height,
        )
    }
}

/** Whether the segment meets the side from [from] to [to], where the two are not parallel. */
private fun crossesProperly(segment: Segment, from: Point, to: Point): Boolean = segmentsCross(segment.a, segment.b, from, to)

/** Whether two segments that are not parallel touch or cross. */
fun segmentsCross(a: Point, b: Point, c: Point, d: Point): Boolean = segmentCrossing(a, b, c, d) { _, _, _, _ -> true } ?: false

/** Where two segments that are not parallel cross, or null; each coordinate is rounded on its own. */
fun crossingOf(a: Point, b: Point, c: Point, d: Point): Point? = segmentCrossing(a, b, c, d) { dx, dy, u, v ->
    Point(a.x + (dx * u).rounded(), a.y + (dy * v).rounded())
}

private inline fun <T> segmentCrossing(a: Point, b: Point, c: Point, d: Point, at: (Long, Long, Double, Double) -> T): T? {
    val abX = b.x.toLong() - a.x
    val abY = b.y.toLong() - a.y
    val cdX = d.x.toLong() - c.x
    val cdY = d.y.toLong() - c.y
    val acX = c.x.toLong() - a.x
    val acY = c.y.toLong() - a.y
    val determinant = abY * cdX - cdY * abX
    if (determinant == 0L) return null
    val first = acY * cdX - cdY * acX
    val second = acY * abX - abY * acX
    val inside = if (determinant >
        0
    ) {
        first in 0..determinant && second in 0..determinant
    } else {
        first in determinant..0 && second in determinant..0
    }
    return if (inside) at(abX, abY, first / determinant.toDouble(), first / determinant.toDouble()) else null
}

private val TURN_TOLERANCE = Angle(0.000000001)
private const val HASH_FACTOR = 31L
