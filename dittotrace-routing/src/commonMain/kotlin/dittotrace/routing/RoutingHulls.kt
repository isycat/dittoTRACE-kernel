package dittotrace.routing

import dittotrace.geometry.Arc
import dittotrace.geometry.CompoundShape
import dittotrace.geometry.Disc
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.PolylineCrossing
import dittotrace.geometry.Rectangle
import dittotrace.geometry.Segment
import dittotrace.geometry.Shape
import dittotrace.geometry.SimplePolygon
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.add
import dittotrace.geometry.crossings
import dittotrace.geometry.lineCrossing
import dittotrace.geometry.lineDistance
import dittotrace.geometry.nearestCornerTo
import dittotrace.geometry.outline
import dittotrace.geometry.resized
import dittotrace.geometry.reversed
import dittotrace.geometry.simplify
import dittotrace.maths.rounded
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sign
import kotlin.math.sqrt

/** How much further than the clearance the router stays from things, against rounding. */
const val HULL_MARGIN: Int = 10

private const val CORNER_SHARE = 1.0 - 0.70710678118654752440
private const val COARSE_ARC_ERROR = 20_000

/** The box at [origin], [clearance] larger on all sides, with [chamfer] cut off its corners. */
fun octagonalHull(origin: Point, size: Point, clearance: Int, chamfer: Int): Polyline {
    val left = origin.x - clearance
    val top = origin.y - clearance
    val right = origin.x + size.x + clearance
    val bottom = origin.y + size.y + clearance
    val hull = Polyline(closed = true)
    hull.add(left, top + chamfer)
    if (chamfer != 0) hull.add(left + chamfer, top)
    hull.add(right - chamfer, top)
    if (chamfer != 0) hull.add(right, top + chamfer)
    hull.add(right, bottom - chamfer)
    if (chamfer != 0) hull.add(right - chamfer, bottom)
    hull.add(left + chamfer, bottom)
    if (chamfer != 0) hull.add(left, bottom - chamfer)
    return hull
}

/** The octagon around a disc of the [width], at [clearance]. */
internal fun octagonAround(center: Point, width: Int, clearance: Int): Polyline =
    octagonalHull(center - Point(width / 2, width / 2), Point(width, width), clearance, ((2 * clearance + width) * CORNER_SHARE).toInt())

/** The outline that the middle of a track keeps to where it passes [shape] at [clearance]. */
fun hullOf(shape: Shape, clearance: Int): Polyline = when (shape) {
    is CompoundShape -> if (shape.parts.size == 1) {
        hullOf(shape.parts[0], clearance)
    } else {
        val hulls = PolygonSet()
        for (part in shape.parts) hulls.addOutline(hullOf(part, clearance))
        hulls.simplify()
        hulls.outline(0)
    }

    is Rectangle -> octagonalHull(shape.origin, shape.size, clearance, 0)

    is Disc -> discHull(shape.center, shape.radius, clearance)

    is ThickSegment -> segmentHull(shape, clearance)

    is Arc -> arcHull(shape, clearance)

    is SimplePolygon -> polygonHull(shape.outline, clearance)

    else -> octagonalHull(shape.box.origin, shape.box.end - shape.box.origin, clearance, 0)
}

private fun discHull(center: Point, radius: Int, clearance: Int) = octagonalHull(
    center - Point(radius, radius),
    Point(2 * radius, 2 * radius),
    clearance,
    (2.0 * CORNER_SHARE * (radius + clearance)).toInt(),
)

private fun Polyline.around(p: Point): Polyline = if (segment(0).side(p) < 0) reversed() else this

fun arcHull(arc: Arc, clearance: Int): Polyline {
    val isMoreThanHalf = abs(arc.sweep.degrees) > 180.0
    if (isMoreThanHalf && (arc.end - arc.start).length < clearance) {
        return discHull(arc.center, arc.radius.rounded(), clearance)
    }
    val d = arc.width / 2 + clearance + Arc.FINE_ERROR
    val x = (2.0 / (1.0 + sqrt(2.0)) * d).toInt() / 2
    val line = arc.toPolyline(COARSE_ARC_ERROR)
    val hull = Polyline(closed = true)
    val back = mutableListOf<Point>()
    val first = line.segment(0)
    hull.addEnd(first.a, first.b - first.a, d, x, isStart = true)
    for (i in 1 until line.segmentCount) {
        val before = line.segment(i - 1)
        val after = line.segment(i)
        val aside = (before.b - before.a).perpendicular.resized(d)
        val asideAfter = (after.b - after.a).perpendicular.resized(d)
        val outside = Segment(before.a + aside, before.b + aside).lineCrossing(Segment(after.a + asideAfter, after.b + asideAfter))
        val inside = Segment(before.a - aside, before.b - aside).lineCrossing(Segment(after.a - asideAfter, after.b - asideAfter))
        hull.add(outside ?: (after.a + aside))
        back += inside ?: (after.a - aside)
    }
    val last = line.segment(line.segmentCount - 1)
    hull.addEnd(last.b, last.b - last.a, d, x, isStart = false)
    for (p in back.asReversed()) hull.add(p)
    return hull.around(first.a)
}

private fun Polyline.addEnd(end: Point, way: Point, d: Int, x: Int, isStart: Boolean) {
    val out = -way.perpendicular.resized(d)
    val aside = -way.perpendicular.resized(x)
    val along = way.resized(x)
    val ahead = way.resized(d)
    if (isStart) {
        add(end + out - along)
        add(end - ahead + aside)
        add(end - ahead - aside)
        add(end - out - along)
    } else {
        add(end - out + along)
        add(end + ahead - aside)
        add(end + ahead + aside)
        add(end + out + along)
    }
}

/** The part of the clearance that the shortest track with an exact hull is longer than. */
private const val EXACT_SHARE = 10

/** Whether a track piece is long enough, against [clearance], for its hull to follow its direction exactly. */
internal fun hasExactHull(piece: ThickSegment, clearance: Int): Boolean =
    piece.segment.a != piece.segment.b && piece.segment.length > clearance / EXACT_SHARE

private fun isNearlyStraight(segment: Segment): Boolean {
    val dx = abs(segment.b.x - segment.a.x)
    val dy = abs(segment.b.y - segment.a.y)
    return dx <= 1 || dy <= 1 || abs(dx - dy) <= 1
}

/** The hull of a track piece. Short pieces have no exact direction, so their hull takes the closest straight or diagonal one. */
fun segmentHull(piece: ThickSegment, clearance: Int): Polyline {
    var reach = clearance
    val d = piece.width.toDouble() / 2.0 + clearance
    val a = piece.segment.a
    var b = piece.segment.b
    if (a != b && !hasExactHull(piece, clearance)) {
        var w = b.x - a.x
        var h = b.y - a.y
        val longer = max(abs(w), abs(h))
        if (!isNearlyStraight(piece.segment)) {
            w = w.sign * longer
            h = h.sign * longer
        } else if (abs(w) <= 1) {
            w = 0
            reach++
        } else if (abs(h) <= 1) {
            h = 0
            reach++
        } else {
            w = w.sign * longer
            h = h.sign * longer
            reach += 2
        }
        b = a + Point(w, h)
    }
    if (a == b) {
        val half = piece.width / 2
        return octagonalHull(a - Point(half, half), Point(piece.width, piece.width), reach, (2.0 * CORNER_SHARE * d).rounded())
    }
    val far = d.rounded()
    val near = (2.0 / (1.0 + sqrt(2.0)) * d / 2.0).rounded()
    val way = b - a
    val out = way.perpendicular.resized(far)
    val aside = way.perpendicular.resized(near)
    val along = way.resized(near)
    val ahead = way.resized(far)
    val hull = Polyline(closed = true)
    hull.add(b + out + along)
    hull.add(b + ahead + aside)
    hull.add(b + ahead - aside)
    hull.add(b - out + along)
    hull.add(a - out - along)
    hull.add(a - ahead - aside)
    hull.add(a - ahead + aside)
    hull.add(a + out - along)
    return hull.around(a)
}

private fun Segment.movedTo(outline: Polyline, clearance: Int): Segment {
    val distance = lineDistance(outline.nearestCornerTo(this))
    val by = (a - b).perpendicular.resized(distance - clearance)
    return Segment(a + by, b + by)
}

/** The octagon around a convex polygon. */
fun polygonHull(outline: Polyline, clearance: Int): Polyline {
    val box = outline.points.box.inflated(clearance)
    val low = box.origin
    val high = box.end
    val tall = high.y - low.y
    val top = Segment(Point(low.x, high.y), high)
    val right = Segment(high, Point(high.x, low.y))
    val bottom = Segment(Point(high.x, low.y), low)
    val left = Segment(low, Point(low.x, high.y))
    fun diagonal(a: Point, b: Point) = Segment(a, b).movedTo(outline, clearance)
    val topRight = diagonal(high, high + Point(tall, -tall))
    val bottomRight = diagonal(Point(high.x, low.y) + Point(tall, tall), Point(high.x, low.y))
    val bottomLeft = diagonal(low, low + Point(-tall, tall))
    val topLeft = diagonal(Point(low.x, high.y) + Point(-tall, -tall), Point(low.x, high.y))
    val hull = Polyline(closed = true)
    fun corner(side: Segment, diagonal: Segment) = side.lineCrossing(diagonal)?.let { hull.add(it) }
    corner(left, bottomLeft)
    corner(bottom, bottomLeft)
    corner(bottom, bottomRight)
    corner(right, bottomRight)
    corner(right, topRight)
    corner(top, topRight)
    corner(top, topLeft)
    corner(left, topLeft)
    return hull
}

/** The places where [line] goes into [hull] or out of it, without those where it only touches a corner or runs along a side. */
fun hullCrossings(hull: Polyline, line: Polyline): List<PolylineCrossing> {
    if (line.size < 2) return emptyList()
    return hull.crossings(line).filter { isProper(hull, line, it) }
}

private fun isProper(hull: Polyline, line: Polyline, crossing: PolylineCrossing): Boolean {
    if (!crossing.isOurCorner && !crossing.isTheirCorner) return true
    val count = hull.segmentCount
    val ours = if (crossing.ours >= count) crossing.ours - count else crossing.ours
    val theirs = crossing.theirs
    val side = hull.segment(ours)
    val sideBefore = if (crossing.isOurCorner) hull.segment((ours + count - 1) % count) else side
    fun isOutside(p: Point) = side.side(p) > 0 || (crossing.isOurCorner && sideBefore.side(p) > 0)
    return if (crossing.isTheirCorner) {
        (theirs > 0 && isOutside(line[theirs - 1])) || (theirs < line.size - 1 && isOutside(line[theirs + 1]))
    } else {
        isOutside(line[theirs]) || isOutside(line[theirs + 1])
    }
}

/** Curves of [shape] as sides that stay outside it. */
internal fun Shape.outerOutline(): Polyline? = toPolygons(Arc.FINE_ERROR, ErrorSide.OUTSIDE).let {
    if (it.outlineCount >
        0
    ) {
        it.outline(0)
    } else {
        null
    }
}
