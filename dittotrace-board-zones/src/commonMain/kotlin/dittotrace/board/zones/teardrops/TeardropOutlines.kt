package dittotrace.board.zones.teardrops

import dittotrace.board.PadShape
import dittotrace.board.TeardropStyle
import dittotrace.board.Track
import dittotrace.board.TrackArc
import dittotrace.board.length
import dittotrace.board.shape
import dittotrace.board.view.BoardView
import dittotrace.board.view.PadItem
import dittotrace.board.view.TrackItem
import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Bezier
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.PointList
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.RealPoint
import dittotrace.geometry.Segment
import dittotrace.geometry.add
import dittotrace.geometry.collides
import dittotrace.geometry.convexHull
import dittotrace.geometry.crossings
import dittotrace.geometry.distanceTo
import dittotrace.geometry.forEach
import dittotrace.geometry.intersect
import dittotrace.geometry.resized
import dittotrace.geometry.rotated
import dittotrace.geometry.rounded
import dittotrace.geometry.toList
import dittotrace.geometry.toReal
import dittotrace.maths.rounded
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** How far the ends of tracks that go on from each other may be apart. */
internal const val TRACK_GAP = 10_000

/** How far the tip of a teardrop is beyond the middle of what it leads to. */
private const val OVERSHOOT = 1_000

/** The least cosine of the turn where a teardrop goes on along a second track. */
private const val LEAST_COSINE = 0.5

/** The part of the radius that a track may pass the middle at and count as going there. */
private const val OFF_CENTER = 0.1

private fun RealPoint.truncated() = Point(x.toInt(), y.toInt())

private fun direction(from: Point, to: Point): RealPoint = (to - from).toReal().let { it / it.length }

/** Finds the outlines of teardrops, on the way of the tracks of [view]. */
internal class TeardropOutlines(private val view: BoardView, private val maxError: Int) {
    /** Where a teardrop starts: on [track], [length] after [start] towards [end]. The way enters the pad at [entry]. */
    private class Way(val track: Track, val start: Point, val end: Point, val entry: Point, val length: Int, val isOnSecond: Boolean)

    /** The two sides of a teardrop: its corners on the track [a] and [b], those at the pad [c] and [e], and the [tip] in it. */
    private class Sides(val a: Point, val b: Point, val tip: Point) {
        var c = Point.ZERO
        var e = Point.ZERO

        val middle: Point get() = (a + b) / 2

        /** Takes [first] and [second] for the corners at the pad, whichever way gives the wider outline. */
        fun setCorners(first: Point, second: Point) {
            val isWider = area(first, second) > area(second, first)
            c = if (isWider) first else second
            e = if (isWider) second else first
        }

        private fun area(c: Point, e: Point) = Polyline(listOf(a, b, c, tip, e), closed = true).area
    }

    /** The outline of a teardrop on [track], a piece of [source], to [target]; null where there is no place for one. */
    fun outline(style: TeardropStyle, track: Track, source: TrackItem, target: TeardropEnd): Polyline? {
        val corners = corners(style, track, source, target) ?: return null
        return Polyline(PointList(corners.size), closed = true).also { line -> corners.forEach { line.add(it) } }
    }

    private fun corners(style: TeardropStyle, track: Track, source: TrackItem, target: TeardropEnd): List<Point>? {
        val way = way(style, track, source, target)?.takeIf { it.start != it.end } ?: return null
        val ahead = direction(way.start, way.end)
        val toPad = if (way.isOnSecond && way.start != way.entry) direction(way.entry, way.start) else ahead
        val width = way.track.width
        val half = if (way.track is TrackArc) max(width / 4, width / 2 - maxError) else width / 2
        val b = way.start + RealPoint(ahead.x * way.length + ahead.y * half, ahead.y * way.length - ahead.x * half).truncated()
        val a = way.start + RealPoint(ahead.x * way.length - ahead.y * half, ahead.y * way.length + ahead.x * half).truncated()
        if (!target.isRound && (target.coversHere(a) || target.coversHere(b))) return null
        val tip = way.entry - (toPad * (depth(way.entry, toPad, target) + OVERSHOOT)).rounded()
        fun side(of: RealPoint) = (RealPoint(of.y, -of.x) * half.toDouble()).rounded()
        val nearB = way.start + side(toPad)
        val nearA = way.start - side(toPad)
        val sides = if (way.isOnSecond) Sides(nearA, nearB, tip) else Sides(a, b, tip)
        if (!setCorners(style, sides, target)) return null
        if (target.isRound) alignCorners(style, sides, way.entry, toPad, half, target)
        val outline = when {
            !style.isCurved -> listOf(sides.a, sides.b, sides.c, sides.tip, sides.e)
            target.isRound -> roundCurves(style, sides, half, toPad, target)
            else -> padCurves(sides, way.entry, target)
        }
        if (!way.isOnSecond) return outline
        // Where the first track turns away from the second, its corner would lie behind the start of the teardrop.
        fun isAhead(far: Point, near: Point, start: Point) = (far - near).toReal().dot((start - near).toReal()) >= 0
        val farB = (way.start + side(ahead)).takeIf { isAhead(it, nearB, b) }
        val farA = (way.start - side(ahead)).takeIf { isAhead(it, nearA, a) }
        return if (style.isCurved) {
            listOfNotNull(b, farB) + outline + listOfNotNull(farA, a)
        } else {
            listOfNotNull(a, b, farB) + outline.drop(1) + listOfNotNull(outline.first(), farA)
        }
    }

    private fun way(style: TeardropStyle, track: Track, source: TrackItem, target: TeardropEnd): Way? {
        val wanted = (target.width * style.lengthRatio).rounded().let { if (style.longest > 0) min(style.longest, it) else it }
        var isTurned = !target.covers(track.start)
        var end = if (isTurned) track.start else track.end
        val inside = if (isTurned) track.end else track.start
        val outline = target.area.outline(0)
        val crossings = if (track is TrackArc) {
            outline.crossings(
                track.arc().toPolyline(maxError),
            )
        } else {
            outline.crossings(Segment(inside, end))
        }
        val entry = crossings.firstOrNull()?.at ?: return null
        var start = entry
        var length = min(wanted, Segment(start, end).length)
        var last = track
        if (length < wanted && style.spansTwoTracks) {
            next(track, source, end)?.let { (next, fromStart) ->
                val nextEnd = if (fromStart) next.end else next.start
                val nextStart = if (fromStart) next.start else next.end
                // A track that only just enters the pad has no direction of its own there.
                if (entry == end || direction(entry, end).dot(direction(nextStart, nextEnd)) >= LEAST_COSINE) {
                    length = min(wanted - length, next.length.toInt())
                    last = next
                    start = nextStart
                    end = nextEnd
                    isTurned = !fromStart
                }
            }
        }
        if (last is TrackArc) {
            val arc = last.arc().let { if (isTurned) it.reversed else it }
            val points = arc.toPolyline(maxError).points.toList().map(arc::nearestPoint)
            if (points.size > 2) {
                val i = points.indices.last { it == 0 || (points[it] - start).length < length }
                start = points[i]
                if (i < points.lastIndex) end = points[i + 1]
                length = min(max(0, length - (start - entry).length), (end - start).length)
            }
        }
        return Way(last, start, end, entry, length, last !== track)
    }

    private fun TrackArc.arc() = Arc(start, mid, end, width)

    /** The track that goes on from the end of [track] at [p], the longest where there are more, and whether it starts there. */
    private fun next(track: Track, source: TrackItem, p: Point): Pair<Track, Boolean>? {
        val shape = track.shape()
        var found: Track? = null
        view.forEach(track.layer, Box(p.x, p.y, p.x, p.y).inflated(TRACK_GAP)) { item ->
            if (item !is TrackItem || item === source || !(item.item.start.isNear(p) || item.item.end.isNear(p))) return@forEach
            if (!checkNotNull(item.shape(track.layer)).collides(shape)) return@forEach
            val best = found
            val order = best?.let { compareValuesBy(item.item, it, Track::length) } ?: 1
            if (order > 0 || (order == 0 && best != null && item.item.id < best.id)) found = item.item
        }
        return found?.let { it to (it.start.isNear(p) && !it.end.isNear(p)) }
    }

    /** How far the tip is behind [entry], which the way leaves in the direction [ahead], at most to the other side of the copper. */
    private fun depth(entry: Point, ahead: RealPoint, target: TeardropEnd): Double {
        val radius = (target.width / 2).toDouble()
        val toMiddle = (target.at - entry).toReal()
        val along = -toMiddle.dot(ahead)
        val wanted = if (target.shape?.kind == PadShape.Kind.CUSTOM) radius else max(along, radius)
        if (target.isRound) {
            val root = along * along - (toMiddle.squaredLength - radius * radius)
            return if (root >= 0) min(wanted, max(0.0, along + sqrt(root) - 2.0 * OVERSHOOT)) else wanted
        }
        val reach = wanted + 2.0 * (target.item as PadItem).placed.radius + OVERSHOOT
        val ways = target.crossings(Segment(entry, entry - (ahead * reach).rounded())).map { (it - entry).length.toDouble() }
        val exit = ways.filter { it > OVERSHOOT }.sorted().firstOrNull { way ->
            !target.area.contains(entry - (ahead * (way + OVERSHOOT)).rounded())
        }
        return min(wanted, max(0.0, (exit ?: 0.0) - 2.0 * OVERSHOOT))
    }

    /** Finds the corners at the pad, where the hull of its copper and the start of the teardrop leaves that start. */
    private fun setCorners(style: TeardropStyle, sides: Sides, target: TeardropEnd): Boolean {
        val wanted = (target.width * style.widthRatio).rounded()
        val copper = target.area.copy()
        if (!target.isRound || style.widthRatio < 1.0 || style.widest in 1 until wanted) {
            val half = (if (style.widest > 0) min(style.widest, wanted) else wanted) / 2
            val axis = sides.tip - sides.middle
            val corners = listOf(Point(0, -half), Point(0, half), Point(axis.length, half), Point(axis.length, -half))
            val strip = Polyline(corners, closed = true).rotated(-Angle.of(axis), Point.ZERO).moved(sides.middle)
            copper.intersect(PolygonSet(strip))
        }
        if (copper.isEmpty()) return false
        val hull = convexHull(PointList.of(listOf(sides.a, sides.b) + copper.outline(0).points.toList())).toList()
        fun beside(i: Int, other: Point) = hull[(i + 1) % hull.size].takeIf { it != other } ?: hull[(i + hull.size - 1) % hull.size]
        val ofA = hull.lastIndexOf(sides.a)
        val ofB = hull.lastIndexOf(sides.b)
        val e = if (ofA >= 0) beside(ofA, sides.b) else hull[if (ofB > 0) ofB - 1 else hull.lastIndex]
        val c = if (ofB >= 0) beside(ofB, sides.a) else hull[if (ofA > 0) ofA - 1 else hull.lastIndex]
        sides.setCorners(c, e)
        return true
    }

    /** Makes the teardrop even on both sides of a track that does not go to the middle of round copper. */
    private fun alignCorners(style: TeardropStyle, sides: Sides, entry: Point, ahead: RealPoint, half: Int, target: TeardropEnd) {
        val radius = target.width / 2
        val across = ahead.perpendicular
        val toMiddle = (target.at - entry).toReal()
        val off = abs(toMiddle.dot(across))
        if (off <= radius * OFF_CENTER || off >= radius) return
        val widest = ((target.width * style.widthRatio).rounded() / 2).let { if (style.widest > 0) min(it, style.widest / 2) else it }
        val reach = min(radius - off, widest.toDouble())
        if (reach <= half) return
        fun onCircle(side: Double): Point {
            val origin = entry.toReal() + ahead * toMiddle.dot(ahead) + across * side
            val from = origin - target.at.toReal()
            val along = from.dot(ahead)
            val root = along * along - (from.squaredLength - radius.toDouble() * radius)
            if (root < 0) return origin.rounded()
            val first = origin + ahead * (-along - sqrt(root))
            val second = origin + ahead * (-along + sqrt(root))
            return (if (first.distanceTo(entry.toReal()) < second.distanceTo(entry.toReal())) first else second).rounded()
        }
        sides.c = onCircle(-reach)
        sides.e = onCircle(reach)
    }

    private fun MutableList<Point>.addCurve(from: Point, first: Point, second: Point, to: Point) {
        Bezier(from.toReal(), first.toReal(), second.toReal(), to.toReal()).toPoints(maxError).forEach { add(it) }
    }

    /** Sides that leave the track along it and meet round copper along its edge, the more so the wider the teardrop is. */
    private fun roundCurves(style: TeardropStyle, sides: Sides, half: Int, ahead: RealPoint, target: TeardropEnd): List<Point> {
        val height = (target.width * style.widthRatio).rounded()
        val share = if (style.widest in 1 until height) style.widthRatio * (style.widest.toDouble() / height) else style.widthRatio
        val radius = max(1, target.width / 2)
        val leastShare = half.toDouble() / radius
        val pull = (share - leastShare) / (1 - leastShare) / radius
        fun onEdge(p: Point): Point {
            val from = p - target.at
            return if (from.length > 0 && abs(from.length - radius) > maxError) target.at + from.resized(radius) else p
        }
        val c = onEdge(sides.c)
        val e = onEdge(sides.e)
        val ofB = 0.5 * (sides.b - c).length
        val ofA = 0.5 * (e - sides.a).length
        val fromC = c - target.at
        val fromE = e - target.at
        return buildList {
            val byB = RealPoint(sides.b.x - ahead.x * ofB, sides.b.y - ahead.y * ofB).truncated()
            val byC = RealPoint(c.x - fromC.y * ofB * pull, c.y + fromC.x * ofB * pull).truncated()
            addCurve(sides.b, byB, byC, c)
            add(sides.tip)
            val byE = RealPoint(e.x + fromE.y * ofA * pull, e.y - fromE.x * ofA * pull).truncated()
            val byA = RealPoint(sides.a.x - ahead.x * ofA, sides.a.y - ahead.y * ofA).truncated()
            addCurve(e, byE, byA, sides.a)
        }
    }

    /** Sides that leave the track along it and go towards where it enters a pad, or along the round corners and ends of the pad. */
    private fun padCurves(sides: Sides, entry: Point, target: TeardropEnd): List<Point> {
        val inwards = entry - sides.middle
        fun byPad(p: Point, length: Int): Point {
            val center = roundingCenter(p, target) ?: return (p + entry) / 2
            return alongRounding(p, center, 0.5 * length, -inwards)
        }
        val ofB = (sides.c - sides.b).length
        val ofA = (sides.e - sides.a).length
        return buildList {
            addCurve(sides.b, sides.b + inwards.resized(ofB / 4), byPad(sides.c, ofB), sides.c)
            add(sides.tip)
            addCurve(sides.e, byPad(sides.e, ofA), sides.a + inwards.resized(ofA / 4), sides.a)
        }
    }

    private fun alongRounding(p: Point, center: Point, length: Double, wanted: Point): Point {
        val from = p - center
        if (from.length == 0) return p
        val one = Point(from.y, -from.x)
        return p + (if (one.dot(wanted) > (-one).dot(wanted)) one else -one).resized(length.rounded())
    }

    /** The middle of the round corner or end of a pad that [p] is on; null where it is not on one. */
    private fun roundingCenter(p: Point, target: TeardropEnd): Point? {
        val shape = target.shape ?: return null
        val pad = (target.item as PadItem).placed
        val halfX = target.size.x / 2
        val halfY = target.size.y / 2
        val own = (p - target.at).rotated(pad.angle)
        val radius = when (shape.kind) {
            PadShape.Kind.ROUNDED_RECTANGLE -> pad.cornerRadius(shape, target.size).takeIf { it > 0 } ?: return null
            PadShape.Kind.OVAL -> min(halfX, halfY)
            else -> return null
        }
        val x = halfX - radius
        val y = halfY - radius
        val isBesideX = abs(own.x) > x
        val isBesideY = abs(own.y) > y
        val isRounded = when {
            shape.kind == PadShape.Kind.ROUNDED_RECTANGLE -> isBesideX && isBesideY
            halfX > halfY -> isBesideX
            else -> isBesideY
        }
        if (!isRounded) return null
        return target.at + Point(if (own.x > 0) x else -x, if (own.y > 0) y else -y).rotated(-pad.angle)
    }
}

/** Whether [p] is the same place but for a gap that tracks may have. */
internal fun Point.isNear(p: Point): Boolean = (this - p).toReal().length <= TRACK_GAP
