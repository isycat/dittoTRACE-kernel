package dittotrace.geometry

import dittotrace.maths.cos
import dittotrace.maths.rounded
import dittotrace.maths.sin
import kotlin.math.abs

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
        val corner = Point(reach, 0).rotated(angle) + center
        if (points.isEmpty() || points.last() != corner) points.add(corner)
        angle += step
    }
    return Polyline(points, closed = true)
}

/** A circle gets as many sides in each of its eighths. */
private fun circleSegments(radius: Int, error: Int, least: Int): Int {
    val count = maxOf(least, arcSegmentCount(radius, error, Angle.FULL))
    val inEighth = (count + 7) / 8
    return inEighth * EIGHTHS
}

private const val EIGHTHS = 8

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

/** Adds the area that the arc covers with its width. */
fun PolygonSet.addArc(arc: Arc, error: Int, side: ErrorSide) {
    val start = arc.start
    val mid = arc.mid
    val end = arc.end
    val width = arc.width
    if (start == end && mid != start) {
        addRing(start + (mid - start) / 2, (start.distanceTo(mid) / 2).rounded(), width, error, side)
        return
    }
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
    val outline = Polyline()
    outline.addArcSides(Circle(from, half), chord.startAngle - Angle.HALF, Angle.HALF, error, side)
    outline.addArcSides(from, mid, to, error.toDouble(), side, half.toDouble())
    outline.addArcSides(Circle(to, half), chord.endAngle, Angle.HALF, error, side)
    if (chord.radius - half > 0) outline.addArcSides(to, mid, from, error.toDouble(), side.opposite, -half.toDouble())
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
    ring.addHole(circleOutline(center, inner, error, side.opposite))
    ring.fracture()
    add(ring)
}

/** Adds the straight sides that stand in for an arc of [circle], and returns how many. */
fun Polyline.addArcSides(circle: Circle, start: Angle, sweep: Angle, error: Int, side: ErrorSide): Int {
    val center = circle.center
    val radius = circle.radius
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

/** Which corners of a rectangle are cut off; top is where y is least. */
data class ChamferedCorners(
    val topLeft: Boolean = false,
    val topRight: Boolean = false,
    val bottomRight: Boolean = false,
    val bottomLeft: Boolean = false,
) {
    val isAny: Boolean get() = topLeft || topRight || bottomRight || bottomLeft
}

fun PolygonSet.chamfered(distance: Int): PolygonSet = PolygonSet(polygons.mapTo(mutableListOf()) { it.chamfered(distance) })

fun PolygonSet.filleted(radius: Int, error: Int): PolygonSet = PolygonSet(polygons.mapTo(mutableListOf()) { it.filleted(radius, error) })

internal const val HALF = 0.5
