package dittotrace.geometry

import dittotrace.maths.acos
import dittotrace.maths.cos
import dittotrace.maths.hypot
import dittotrace.maths.rounded
import dittotrace.maths.sin
import dittotrace.maths.tan
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

private const val LEAST_CORNER_SEGMENTS = 16

/**
 * Adds a rectangle about [center] with corners rounded by [radius] or cut off by [chamferRatio] of its shorter side, its
 * sides moved out by [inflation] and then turned.
 */
fun PolygonSet.addRoundedRectangle(
    center: Point,
    size: Point,
    radius: Int,
    error: Int,
    side: ErrorSide,
    rotation: Angle = Angle.ZERO,
    chamferRatio: Double = 0.0,
    chamfered: ChamferedCorners = ChamferedCorners(),
    inflation: Int = 0,
) {
    var half = size / 2
    var cornerRadius = radius
    var chamferLoss = 0.0
    if (inflation < 0) {
        half = Point(maxOf(1, half.x + inflation), maxOf(1, half.y + inflation))
        chamferLoss = inflation * (2.0 - ROOT_2)
        cornerRadius = maxOf(0, radius + inflation)
    }
    val chamfer = maxOf(0, (chamferRatio * minOf(size.x, size.y) + chamferLoss).rounded())
    val corners = mutableListOf<RoundedCorner>()
    fun add(x: Int, y: Int, isCut: Boolean, before: Point, after: Point) {
        when {
            !isCut -> corners.add(RoundedCorner(Point(x, y), cornerRadius))
            chamfer == 0 -> corners.add(RoundedCorner(Point(x, y)))
            else -> {
                corners.add(RoundedCorner(Point(x, y) + before * chamfer))
                corners.add(RoundedCorner(Point(x, y) + after * chamfer))
            }
        }
    }
    add(-half.x, -half.y, chamfered.topLeft, Point(0, 1), Point(1, 0))
    add(half.x, -half.y, chamfered.topRight, Point(-1, 0), Point(0, 1))
    add(half.x, half.y, chamfered.bottomRight, Point(0, -1), Point(-1, 0))
    add(-half.x, half.y, chamfered.bottomLeft, Point(1, 0), Point(0, -1))
    if (chamfered.isAny) removeRepeated(corners)
    addOutline(CornerRounding(maxOf(0, inflation), error, side).outline(corners).placed(rotation, center))
}

/**
 * A trapezoid about [center]: a rectangle whose left side is longer than its right by the x of [delta] at each end, and
 * whose lower side is longer than its upper by the y, and then turned by [rotation].
 */
class Trapezoid(val center: Point, val size: Point, val delta: Point = Point.ZERO, val rotation: Angle = Angle.ZERO)

/** Adds [shape] with its sides moved out by [inflation]. */
fun PolygonSet.addTrapezoid(shape: Trapezoid, inflation: Int, error: Int, side: ErrorSide) {
    var half = shape.size / 2
    var dx = shape.delta.x
    var dy = shape.delta.y
    var corners = mutableListOf<RoundedCorner>()
    fun put(vararg places: Int) {
        corners = MutableList(places.size / 2) { RoundedCorner(Point(places[2 * it], places[2 * it + 1])) }
    }
    if (inflation < 0) {
        if (dx == 0 && dy == 0) {
            half = Point(maxOf(1, half.x + inflation), maxOf(1, half.y + inflation))
        } else if (dx != 0) {
            val slope = dx.toDouble() / half.x
            val loss = (hypot(half.x.toDouble(), dx.toDouble()) * inflation / half.x).rounded()
            half = Point(maxOf(1, half.x + inflation), maxOf(1, half.y + loss))
            dx = (half.x * slope).rounded()
            // Shrinking can leave a triangle.
            if (dx > half.y) put(-half.x, -half.y - dx, (half.y / slope).rounded(), 0, -half.x, half.y + dx)
        } else {
            val slope = dy.toDouble() / half.y
            val loss = (hypot(half.y.toDouble(), dy.toDouble()) * inflation / half.y).rounded()
            half = Point(maxOf(1, half.x + loss), maxOf(1, half.y + inflation))
            dy = (half.y * slope).rounded()
            if (dy > half.x) put(0, -(half.x / slope).rounded(), half.x + dy, half.y, -half.x - dy, half.y)
        }
    }
    if (corners.isEmpty()) {
        put(-half.x + dy, -half.y - dx, half.x - dy, -half.y + dx, half.x + dy, half.y - dx, -half.x - dy, half.y + dx)
        if (abs(dy) == abs(half.x) || abs(dx) == abs(half.y)) removeRepeated(corners)
    }
    addOutline(CornerRounding(maxOf(0, inflation), error, side).outline(corners).placed(shape.rotation, shape.center))
}

private fun removeRepeated(corners: MutableList<RoundedCorner>) {
    var next = corners[0].at
    for (i in corners.indices.reversed()) if (corners[i].at == next) corners.removeAt(i) else next = corners[i].at
}

private fun Polyline.placed(rotation: Angle, center: Point) = (if (rotation.isZero) this else rotated(rotation)).moved(center)

/** Rounds the corners of convex outlines that go clockwise as seen where y points down, their sides moved out by [inflation]. */
private class CornerRounding(private val inflation: Int, private val error: Int, private val side: ErrorSide) {
    fun outline(corners: List<RoundedCorner>): Polyline {
        val outline = Polyline()
        for (i in corners.indices) {
            val before = corners[if (i == 0) corners.lastIndex else i - 1].at
            val after = corners[if (i == corners.lastIndex) 0 else i + 1].at
            if (inflation == 0 && corners[i].radius == 0) {
                outline.add(corners[i].at)
            } else {
                outline.addRounded(CornerArc(corners[i], before, after, inflation))
            }
        }
        outline.isClosed = true
        return outline
    }

    private fun Polyline.addRounded(arc: CornerArc) {
        val segments = maxOf(LEAST_CORNER_SEGMENTS, arcSegmentCount(arc.radius, error, Angle.FULL))
        val step = Angle.FULL / segments.toDouble()
        // The first and the last side are of the same length.
        var rest = arc.sweep
        while (rest > step) rest -= step
        val first = if (rest.isZero) step else (step + rest) / 2.0
        if (side == ErrorSide.INSIDE) {
            add(arc.start)
            addSides(arc, arc.start, first, arc.sweep, step)
            add(Segment(arc.at, arc.center).reflect(arc.start))
        } else {
            val overshoot = if (side == ErrorSide.OUTSIDE) cornerOvershoot(arc.radius, segments) else 0
            addOutside(arc, arc.start + arc.incoming.perpendicular.resized(-overshoot), first, step)
        }
    }

    /** Only sides that cross the outline as it was before rounding are taken, or the corner would get ears. */
    private fun Polyline.addOutside(arc: CornerArc, start: Point, first: Angle, step: Angle) {
        val edge = Segment(arc.at - arc.incoming, arc.at)
        var angle = first
        var sweep = arc.sweep
        var last = start
        var end = arc.at
        var isAcross = false
        while (angle < sweep && !isAcross) {
            val p = (start - arc.center).rotated(-angle) + arc.center
            angle += step
            isAcross = edge.side(p) > 0
            if (isAcross) {
                edge.lineCrossing(Segment(last, p))?.let { crossing ->
                    add(crossing)
                    add(p)
                    end = Segment(arc.at, arc.center).reflect(crossing)
                }
            } else {
                sweep -= step
                last = p
            }
        }
        addSides(arc, start, angle, sweep, step)
        add(end)
    }

    private fun Polyline.addSides(arc: CornerArc, start: Point, first: Angle, sweep: Angle, step: Angle) {
        var angle = first
        while (angle < sweep) {
            add((start - arc.center).rotated(-angle) + arc.center)
            angle += step
        }
    }
}

/** A corner whose sides are moved out by [inflation], with the arc that rounds it. */
private class CornerArc(corner: RoundedCorner, before: Point, after: Point, inflation: Int) {
    val incoming = corner.at - before
    val at: Point
    val radius: Int
    val sweep: Angle
    val start: Point
    val center: Point

    init {
        val outgoing = after - corner.at
        val isSquare = (incoming.x == 0 && outgoing.y == 0) || (incoming.y == 0 && outgoing.x == 0)
        val dot = incoming.x.toDouble() * outgoing.x + incoming.y.toDouble() * outgoing.y
        val angle = if (isSquare) 0.0 else acos(dot / (incoming.length.toDouble() * outgoing.length))
        sweep = if (isSquare) Angle.QUARTER else Angle.ofRadians(angle)
        // The tangent of half the angle inside the corner.
        val slope = if (isSquare) 1.0 else tan((PI - angle) / 2)
        val isMoved = inflation != 0 && slope != 0.0
        radius = if (isMoved) corner.radius + inflation else corner.radius
        at = if (isMoved) {
            corner.at + (incoming.resized((inflation / slope).toInt()) + incoming.perpendicular.resized(-inflation))
        } else {
            corner.at
        }
        start = at - incoming.resized((if (slope > 0) radius / slope else 0.0).toInt())
        center = start + incoming.perpendicular.resized(radius)
    }
}

/** The polygon with every corner cut off [distance] from it, or in the middle of a side that is shorter than twice that. */
fun Polygon.chamfered(distance: Int): Polygon = withCorners(distance) { x, y, a, b, lengthA, lengthB, line ->
    val reach = minOf(distance.toDouble(), HALF * lengthA, HALF * lengthB)
    line.add(Point(x + (reach * a.x / lengthA).rounded(), y + (reach * a.y / lengthA).rounded()))
    line.add(Point(x + (reach * b.x / lengthB).rounded(), y + (reach * b.y / lengthB).rounded()))
}

/** The polygon with every corner rounded by [radius], or by less where the sides are too short for it. */
fun Polygon.filleted(radius: Int, error: Int): Polygon = withCorners(radius) { x, y, a, b, lengthA, lengthB, line ->
    val cosine = a.dot(b) / (lengthA * lengthB)
    val slope = sqrt(2.0 / (1 + cosine) - 1)
    if (slope.isInfinite()) return@withCorners
    val reach = minOf(radius.toDouble(), HALF * lengthA * slope, HALF * lengthB * slope)
    val alongA = a / lengthA
    val alongB = b / lengthB
    val both = alongA + alongB
    val centerDistance = reach / sqrt(HALF * (1 - cosine))
    val sum = sqrt(both.x * both.x + both.y * both.y)
    val center = RealPoint(x + centerDistance * both.x / sum, y + centerDistance * both.y / sum)
    val back = reach / sqrt(2 / (1 + cosine) - 1)
    val start = RealPoint(x + back * a.x / lengthA - center.x, y + back * a.y / lengthA - center.y)
    val end = RealPoint(x + back * b.x / lengthB - center.x, y + back * b.y / lengthB - center.y)
    val sweep = acos((start.dot(end) / (reach * reach)).coerceIn(-1.0, 1.0))
    val segments = arcSegmentCount(reach.toInt(), error, Angle.ofRadians(sweep))
    val step = if (a.cross(b) <= 0) -sweep / segments else sweep / segments
    val from = dittotrace.maths.atan2(-start.y, start.x)
    val first = center + start
    if (first.x.isNaN() || first.y.isNaN()) return@withCorners
    var last = first.rounded()
    line.add(last)
    for (j in 1..segments) {
        val p = RealPoint(center.x + cos(from + j * step) * reach, center.y - sin(from + j * step) * reach)
        if (p.x.isNaN() || p.y.isNaN() || p.rounded() == last) continue
        last = p.rounded()
        line.add(last)
    }
}

private inline fun Polygon.withCorners(size: Int, corner: (Int, Int, RealPoint, RealPoint, Double, Double, Polyline) -> Unit): Polygon {
    if (size == 0) return copy()
    return map { old ->
        val line = Polyline()
        val points = PointList(old.size)
        old.points.forEach { if (points.isEmpty() || points.last() != it) points.add(it) }
        while (points.size > 1 && points.last() == points.first()) points.removeLast()
        for (i in points.indices) {
            val at = points[i].toReal()
            val a = points[if (i == 0) points.lastIndex else i - 1].toReal() - at
            val b = points[if (i == points.lastIndex) 0 else i + 1].toReal() - at
            // A spike has no corner to cut.
            if (a.x + b.x == 0.0 && a.y + b.y == 0.0) continue
            corner(points[i].x, points[i].y, a, b, hypot(a.x, a.y), hypot(b.x, b.y), line)
        }
        line.isClosed = true
        line
    }
}

/** A corner of a convex outline and the radius it is rounded with. */
private class RoundedCorner(val at: Point, val radius: Int = 0)
