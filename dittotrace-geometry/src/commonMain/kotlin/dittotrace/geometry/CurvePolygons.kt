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

// Curved shapes as polygons. The straight sides are up to an error off the curve, inside it or outside it.

/** Adds a circle. At least [leastSegments] sides stand in for it, and always a multiple of eight. */
fun PolygonSet.addCircle(center: Point, radius: Int, error: Int, side: ErrorSide, leastSegments: Int = 0) {
    addOutline(circleOutline(center, radius, error, side, leastSegments))
}

fun circleOutline(center: Point, radius: Int, error: Int, side: ErrorSide, leastSegments: Int = 0): Polyline {
    val segments = circleSegments(radius, error, leastSegments)
    val step = Angle.FULL / segments.toDouble()
    val reach = outerRadius(radius, segments, side)
    val points = PointList(segments)
    var angle = step / 2.0
    while (angle < Angle.FULL) {
        points.add(Point(reach, 0).rotated(angle) + center)
        angle += step
    }
    return Polyline(points, closed = true)
}

private fun circleSegments(radius: Int, error: Int, least: Int) =
    (maxOf(least, arcSegmentCount(radius, error, Angle.FULL)) + 7) / 8 * 8

/** The radius of the corners of a polygon that is off a circle on one [side] only. */
private fun outerRadius(radius: Int, segments: Int, side: ErrorSide) =
    if (side == ErrorSide.OUTSIDE) radius + cornerOvershoot(radius, segments) else radius

/** Adds the area within half of [width] of the segment from [start] to [end]. */
fun PolygonSet.addOval(start: Point, end: Point, width: Int, error: Int, side: ErrorSide, leastSegments: Int = 0) {
    val radius = width / 2
    val segments = circleSegments(radius, error, leastSegments)
    val step = Angle.FULL / segments.toDouble()
    val reach = outerRadius(radius, segments, side)
    val isTurned = end.x < start.x
    val origin = if (isTurned) end else start
    val along = if (isTurned) start - end else end - start
    val length = along.length
    // It is made level from (0, 0) on and then turned into place.
    val shape = PolygonSet()
    val points = PointList()
    fun add(p: Point) {
        if (points.isEmpty() || points.last() != p) points.add(p)
    }
    fun addEnd(x: Int, y: Int) {
        add(Point(x, y))
        var angle = step / 2.0
        while (angle < Angle.HALF) {
            add(Point(0, y).rotated(angle) + Point(x, 0))
            angle += step
        }
        add(Point(x, -y))
    }
    addEnd(length, reach)
    addEnd(0, -reach)
    shape.addOutline(Polyline(points, closed = true))
    // Rounded ends that stick out make the straight sides too wide.
    shape.intersect(PolygonSet(Box(-reach - 2, -radius, reach + length + 2, radius)))
    add(shape.rotated(-Angle.of(along)).moved(origin))
}

/** Adds the area within half of [width] of the arc. */
fun PolygonSet.addArc(start: Point, mid: Point, end: Point, width: Int, error: Int, side: ErrorSide) {
    val height = Segment(start, end).distanceTo(mid)
    if (height <= 1) {
        addOval(start, end, width + height, error, side)
        return
    }
    val isTurned = (mid - start).cross(end - start) < 0
    val from = if (isTurned) end else start
    val to = if (isTurned) start else end
    val chord = ArcChord.of(from, mid, to)
    if (chord == null) {
        addOval(start, end, width, error, side)
        return
    }
    val half = width / 2
    val otherSide = if (side == ErrorSide.INSIDE) ErrorSide.OUTSIDE else ErrorSide.INSIDE
    val outline = Polyline()
    outline.addArcSides(from, half, chord.startAngle - Angle.HALF, Angle.HALF, error, side)
    outline.addArcSides(from, mid, to, error.toDouble(), side, half.toDouble())
    outline.addArcSides(to, half, chord.endAngle, Angle.HALF, error, side)
    if (chord.radius - half > 0) outline.addArcSides(to, mid, from, error.toDouble(), otherSide, -half.toDouble())
    addOutline(outline)
}

/** Adds a ring whose middle line has [radius], as one outline with a corridor to its hole. */
fun PolygonSet.addRing(center: Point, radius: Int, width: Int, error: Int, side: ErrorSide) {
    val inner = radius - width / 2
    if (inner <= 0) {
        addCircle(center, radius + width / 2, error, side)
        return
    }
    val ring = PolygonSet()
    ring.addCircle(center, inner + width, error, side)
    ring.addHole(circleOutline(center, inner, error, if (side == ErrorSide.OUTSIDE) ErrorSide.INSIDE else ErrorSide.OUTSIDE))
    ring.fracture()
    add(ring)
}

/** Adds the straight sides that stand in for an arc about [center], and returns how many. */
fun Polyline.addArcSides(center: Point, radius: Int, start: Angle, sweep: Angle, error: Int, side: ErrorSide): Int {
    val count = if (radius >= error) arcSegmentCount(radius, error, sweep) + 1 else 2
    val step = sweep / count.toDouble()
    fun add(reach: Int, angle: Angle) = add(Point((center.x + reach * angle.cos()).rounded(), (center.y + reach * angle.sin()).rounded()))
    var angle = start
    if (side == ErrorSide.INSIDE) {
        repeat(count + 1) {
            add(radius, angle)
            angle += step
        }
        return count
    }
    // The middles of the sides touch the arc, so there is half a side at each end.
    val reach = radius + cornerOvershoot(radius, abs((count * 360.0 / sweep.degrees).rounded()))
    add(radius, start)
    angle += step / 2.0
    repeat(count) {
        add(reach, angle)
        angle += step
    }
    add(radius, start + sweep)
    return count
}

/** Adds the sides for the arc through three points, moved out from its centre by [offset]. Returns 0 for a straight one. */
fun Polyline.addArcSides(start: Point, mid: Point, end: Point, error: Double, side: ErrorSide, offset: Double = 0.0): Int {
    val chord = ArcChord.of(start, mid, end)
    if (chord == null) {
        add(start)
        if (end != start) add(end)
        return 0
    }
    val radius = chord.radius + offset
    val size = minOf(abs(radius), Int.MAX_VALUE.toDouble()).rounded()
    val sweep = chord.sweepRadians
    val count = if (size >= error) arcSegmentCount(size, error.toInt(), Angle.ofRadians(sweep)) + 1 else 2
    val step = sweep / count
    val added = PointList(count + 2)
    fun put(angle: Double, reach: Double): Boolean {
        val p = chord.middle + chord.along * (reach * sin(angle)) + chord.toCenter * (chord.centerDistance - reach * cos(angle))
        if (!(abs(p.x) <= Int.MAX_VALUE && abs(p.y) <= Int.MAX_VALUE)) return false
        added.add(p.rounded())
        return true
    }
    val sidesOfCircle = abs((count * 360.0 / Angle.ofRadians(sweep).degrees).rounded())
    val isInRange = if (side == ErrorSide.INSIDE || sidesOfCircle <= 0) {
        (0..count).all { put(-sweep / 2 + step * it, radius) }
    } else {
        val reach = radius + cornerOvershoot(size, sidesOfCircle)
        put(-sweep / 2, radius) && (0 until count).all { put(-sweep / 2 + step * (it + HALF), reach) } && put(sweep / 2, radius)
    }
    if (!isInRange) {
        clear()
        add(start)
        add(end)
        return 0
    }
    added.forEach { add(it) }
    return count
}

/** A corner of a convex outline and the radius it is rounded with. */
private class RoundedCorner(val at: Point, val radius: Int = 0)

/** Which corners of a rectangle are cut off; top is where y is least. */
data class ChamferedCorners(
    val topLeft: Boolean = false,
    val topRight: Boolean = false,
    val bottomRight: Boolean = false,
    val bottomLeft: Boolean = false,
) {
    val isAny: Boolean get() = topLeft || topRight || bottomRight || bottomLeft
}

internal fun PolygonSet.addRoundedRectangle(rectangle: Rectangle, error: Int) {
    val box = rectangle.box
    addRoundedRectangle(box.center, Point(box.width.toInt(), box.height.toInt()), rectangle.cornerRadius, error, ErrorSide.INSIDE)
}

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
    addRounded(corners, maxOf(0, inflation), error, side, rotation, center)
}

/**
 * Adds a trapezoid about [center]: a rectangle whose left side is longer than its right by [deltaX] at each end, and whose
 * lower side is longer than its upper by [deltaY], its sides moved out by [inflation] and then turned.
 */
fun PolygonSet.addTrapezoid(
    center: Point,
    size: Point,
    rotation: Angle,
    deltaX: Int,
    deltaY: Int,
    inflation: Int,
    error: Int,
    side: ErrorSide,
) {
    var half = size / 2
    var dx = deltaX
    var dy = deltaY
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
    addRounded(corners, maxOf(0, inflation), error, side, rotation, center)
}

private fun removeRepeated(corners: MutableList<RoundedCorner>) {
    var next = corners[0].at
    for (i in corners.indices.reversed()) if (corners[i].at == next) corners.removeAt(i) else next = corners[i].at
}

private fun PolygonSet.addRounded(corners: List<RoundedCorner>, inflation: Int, error: Int, side: ErrorSide, rotation: Angle, center: Point) {
    val outline = Polyline()
    for (i in corners.indices) {
        val before = corners[if (i == 0) corners.lastIndex else i - 1].at
        val after = corners[if (i == corners.lastIndex) 0 else i + 1].at
        outline.addRoundedCorner(corners[i], before, after, inflation, error, side)
    }
    outline.isClosed = true
    addOutline((if (rotation.isZero) outline else outline.rotated(rotation)).moved(center))
}

/** Adds one corner of a convex outline that goes clockwise as seen where y points down. */
private fun Polyline.addRoundedCorner(corner: RoundedCorner, before: Point, after: Point, inflation: Int, error: Int, side: ErrorSide) {
    if (inflation == 0 && corner.radius == 0) {
        add(corner.at)
        return
    }
    val incoming = corner.at - before
    val outgoing = after - corner.at
    var at = corner.at
    var radius = corner.radius
    var sweep = Angle.QUARTER
    // The tangent of half the angle inside the corner.
    var slope = 1.0
    if (!((incoming.x == 0 && outgoing.y == 0) || (incoming.y == 0 && outgoing.x == 0))) {
        val dot = incoming.x.toDouble() * outgoing.x + incoming.y.toDouble() * outgoing.y
        val angle = acos(dot / (incoming.length.toDouble() * outgoing.length))
        slope = tan((PI - angle) / 2)
        sweep = Angle.ofRadians(angle)
    }
    if (inflation != 0 && slope != 0.0) {
        radius += inflation
        at += incoming.resized((inflation / slope).toInt()) + incoming.perpendicular.resized(-inflation)
    }
    val segments = maxOf(LEAST_CORNER_SEGMENTS, arcSegmentCount(radius, error, Angle.FULL))
    val step = Angle.FULL / segments.toDouble()
    // The first and the last side are of the same length.
    var rest = sweep
    while (rest > step) rest -= step
    var angle = if (rest.isZero) step else (step + rest) / 2.0
    var start = at - incoming.resized((if (slope > 0) radius / slope else 0.0).toInt())
    val center = start + incoming.perpendicular.resized(radius)
    val end: Point
    if (side == ErrorSide.INSIDE) {
        end = Segment(at, center).reflect(start)
        add(start)
    } else {
        start += incoming.perpendicular.resized(-cornerOvershoot(radius, segments))
        // Only sides that cross the outline as it was before rounding are taken, or the corner would get ears.
        val edge = Segment(at - incoming, at)
        var last = start
        var found = at
        while (angle < sweep) {
            val p = (start - center).rotated(-angle) + center
            angle += step
            if (edge.side(p) > 0) {
                val crossing = edge.lineCrossing(Segment(last, p)) ?: break
                add(crossing)
                add(p)
                found = Segment(at, center).reflect(crossing)
                break
            }
            sweep -= step
            last = p
        }
        end = found
    }
    while (angle < sweep) {
        add((start - center).rotated(-angle) + center)
        angle += step
    }
    add(end)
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

private inline fun Polygon.withCorners(
    size: Int,
    corner: (Int, Int, RealPoint, RealPoint, Double, Double, Polyline) -> Unit,
): Polygon {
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

fun PolygonSet.chamfered(distance: Int): PolygonSet = PolygonSet(polygons.mapTo(mutableListOf()) { it.chamfered(distance) })

fun PolygonSet.filleted(radius: Int, error: Int): PolygonSet = PolygonSet(polygons.mapTo(mutableListOf()) { it.filleted(radius, error) })

private const val LEAST_CORNER_SEGMENTS = 16
private const val HALF = 0.5
