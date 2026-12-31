package dittotrace.geometry

import dittotrace.maths.rounded
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/** Which way something is turned over. */
enum class Flip { LEFT_RIGHT, TOP_BOTTOM }

/**
 * An arc through three points, drawn [width] wide. The points are what is stored; the centre and radius follow from
 * them. An arc whose start and end are one point is a full circle, and one whose points are in line is a straight line.
 */
class Arc private constructor(val start: Point, val mid: Point, val end: Point, override val width: Int, known: Arc?) :
    Shape(),
    Curve {
    constructor(start: Point, mid: Point, end: Point, width: Int = 0) : this(start, mid, end, width, null)

    override val center: Point = known?.center ?: arcCenter(start, mid, end)
    val radius: Double = known?.radius ?: (start.toReal() - center.toReal()).let { sqrt(it.squaredLength) }

    val startAngle: Angle get() = Angle.between(center, start).normalized()
    val endAngle: Angle get() = Angle.between(center, end).normalized()

    /** How far the arc turns: above zero where the angle grows from the start to the end. */
    val sweep: Angle = known?.sweep ?: when {
        start == end -> Angle.FULL
        isStraight -> Angle.ZERO
        else -> {
            val angle = Angle.between(center, end) - Angle.between(center, start)
            if (isAnticlockwise) {
                if (angle < Angle.ZERO) angle + Angle.FULL else angle
            } else {
                if (angle > Angle.ZERO) angle - Angle.FULL else angle
            }
        }
    }

    /** The box around the middle of the line. */
    private val lineBox: Box = known?.lineBox ?: findLineBox()

    override val box: Box get() = if (width == 0) lineBox else lineBox.inflated((width / 2.0).rounded() + 1)
    override val isSolid: Boolean get() = true
    val chord: Segment get() = Segment(start, end)
    val circle: Circle get() = Circle(center, radius.toInt())
    val reversed: Arc get() = Arc(end, mid, start, width)

    val isAnticlockwise: Boolean get() = orientation(mid, end, start) > 0
    val isClockwise: Boolean get() = !isAnticlockwise

    /** Whether the three points are in line, the middle one between the others. */
    val isStraight: Boolean get() = Segment(start, mid).isNearlyInLineWith(Segment(mid, end)) && (mid - start).dot(end - mid) > 0

    /** Whether the centre is too far off for the arc to be worked with as part of a circle. */
    val isFlat: Boolean get() = radius >= FLAT_RADIUS

    val length: Double get() {
        val angle = sweep
        return if (angle.isZero) chord.length.toDouble() else abs(radius * angle.radians)
    }

    fun withWidth(width: Int): Arc = Arc(start, mid, end, width, this)

    override fun equals(other: Any?): Boolean =
        other is Arc && start == other.start && end == other.end && mid == other.mid && width == other.width

    override fun hashCode(): Int = ((start.packed * HASH_FACTOR + mid.packed) * HASH_FACTOR + end.packed).hashCode()

    override fun toString(): String = "arc $start $mid $end width $width"

    /** Whether the direction from the centre to [p] is one the arc covers. */
    fun coversDirection(p: Point): Boolean {
        val from = startAngle
        val to = from + sweep
        var angle = Angle.of(p - center).normalized()
        if (sweep >= Angle.ZERO) {
            while (angle < from) angle += Angle.FULL
            return angle <= to
        }
        while (angle > from) angle -= Angle.FULL
        return angle >= to
    }

    /** The point of the middle of the line nearest to [p]. */
    fun nearestPoint(p: Point): Point {
        val nearest = circle.nearestPoint(p)
        return when {
            (nearest - start).squaredLength <= END_TOLERANCE -> start
            (nearest - end).squaredLength <= END_TOLERANCE -> end
            coversDirection(nearest) -> nearest
            (p - start).squaredLength <= (p - end).squaredLength -> start
            else -> end
        }
    }

    /** Whether a check at [clearance] sees this arc as the whole circle: the gap between its ends is too narrow to matter. */
    fun actsAsCircle(clearance: Int): Boolean =
        width == 0 && sweep.degrees > Angle.HALF.degrees && (start - end).squaredLength < clearance.toLong() * clearance

    override fun collides(p: Point, clearance: Int, contact: Contact?): Boolean {
        val reach = clearance + width / 2
        if (p !in box.inflated(reach)) return false
        if (isFlat) return collidesFlat(p, reach, contact)
        val circle = circle
        var nearest = circle.nearestPoint(p.toReal())
        var distance = nearest.distanceTo(p.toReal()).rounded()
        val angle = Angle.of(p - center)
        if (distance == 0) {
            // The square root is not rounded before the difference is taken, so that it keeps the fraction.
            distance = (radius - sqrt((p - center).squaredLength.toDouble())).rounded()
            nearest = (center + Point(radius.toInt(), 0)).toReal().rotated(center.toReal(), -angle)
        }
        if (start != end) {
            val turned = (angle.normalized() - startAngle).normalized()
            val last = (endAngle - startAngle).normalized()
            if (if (sweep > Angle.ZERO) turned > last else turned < last) {
                val toStart = (p - start).length
                val toEnd = (p - end).length
                distance = minOf(toStart, toEnd)
                nearest = (if (toStart < toEnd) start else end).toReal()
            }
        }
        val isHit = distance <= reach
        if (isHit && contact != null) {
            contact.at = Point(nearest.x.toInt(), nearest.y.toInt())
            contact.distance = maxOf(0, distance - width / 2)
        }
        return isHit
    }

    private fun collidesFlat(p: Point, reach: Int, contact: Contact?): Boolean {
        val first = Segment(start, mid)
        val second = Segment(mid, end)
        val toFirst = first.distanceTo(p)
        val toSecond = second.distanceTo(p)
        val distance = minOf(toFirst, toSecond)
        if (distance > reach) return false
        contact?.distance = maxOf(0, distance - width / 2)
        contact?.at = (if (toFirst <= toSecond) first else second).nearestPoint(p)
        return true
    }

    override fun collides(segment: Segment, clearance: Int, contact: Contact?): Boolean {
        if (isFlat) return collidesFlat(segment, clearance, contact)
        if (actsAsCircle(clearance)) {
            val inner = (radius - clearance).toInt().toLong()
            val inside = (segment.a - center).squaredLength < inner * inner && (segment.b - center).squaredLength < inner * inner
            return !inside && Disc(circle).collides(segment, clearance, contact)
        }
        val candidates = circle.crossings(segment)
        candidates.add(segment.nearestPoint(center))
        candidates.add(segment.nearestPoint(start))
        candidates.add(segment.nearestPoint(end))
        candidates.add(segment.a)
        candidates.add(segment.b)
        return collidesAny(candidates, clearance, contact)
    }

    /** Whether any of [points] collides; [contact] is then about the closest. */
    private fun collidesAny(points: PointList, clearance: Int, contact: Contact?): Boolean {
        var least = Int.MAX_VALUE
        var nearest = Point.ZERO
        points.forEach { p ->
            if (!collides(p, clearance, contact)) return@forEach
            if (contact == null) return true
            if (contact.distance < least) {
                least = contact.distance
                nearest = contact.at
            }
        }
        if (least == Int.MAX_VALUE) return false
        contact?.distance = least
        contact?.at = nearest
        return true
    }

    /** A flat arc is judged by its two chords, with room for how far it bulges from them. */
    private fun collidesFlat(segment: Segment, clearance: Int, contact: Contact?): Boolean {
        val nearest = NearestPair()
        val pair = NearestPair()
        var longest = 0L
        for (chord in arrayOf(Segment(start, mid), Segment(mid, end))) {
            chord.nearestPoints(segment, pair)
            nearest.offer(pair.first, pair.second, pair.squaredDistance)
            longest = maxOf(longest, chord.squaredLength)
        }
        val quarter = longest / 4.0
        val bulge = quarter / (radius + sqrt(maxOf(0.0, radius * radius - quarter)))
        val allowance = ceil(bulge).toInt() + width / 2
        val limit = clearance.toLong() + allowance
        if (nearest.squaredDistance > limit * limit) return false
        contact?.distance = maxOf(0, sqrt(nearest.squaredDistance.toDouble()).rounded() - allowance)
        contact?.at = nearest.first
        return true
    }

    /** Where the arc meets the endless line through [line]. */
    fun lineCrossings(line: Segment): PointList = if (line.isPoint || isFlat) PointList(0) else covered(circle.lineCrossings(line))

    fun crossings(other: Circle): PointList = if (isFlat) PointList(0) else covered(circle.crossings(other))

    fun crossings(other: Arc): PointList =
        if (isFlat || other.isFlat) PointList(0) else other.covered(covered(circle.crossings(other.circle)))

    private fun covered(points: PointList): PointList {
        val found = PointList(points.size)
        points.forEach { if (coversDirection(it)) found.add(it) }
        return found
    }

    /** The box that holds the ends, the middle and each of the circle's extremes that the arc passes. */
    private fun findLineBox(): Box {
        var box = Box.ofCorners(start, end).merged(mid)
        if (isFlat) return box
        var from = startAngle
        var to = from + sweep
        if (from > to) from = to.also { to = from }
        val reach = radius.rounded()
        for (quarter in ceil(from.degrees / QUARTER).toInt()..kotlin.math.floor(to.degrees / QUARTER).toInt()) {
            box = box.merged(
                center + when (quarter.mod(QUARTERS)) {
                    0 -> Point(reach, 0)
                    1 -> Point(0, reach)
                    2 -> Point(-reach, 0)
                    else -> Point(0, -reach)
                },
            )
        }
        return box
    }

    /** The straight lines that stand in for the arc, half their error on each side; the ends are exact. */
    fun toPolyline(error: Int = FINE_ERROR): Polyline {
        val half = maxOf(1.0, error / 2.0)
        val outer = radius + width / 2.0
        val points = PointList()
        points.add(start)
        if (outer >= half && !sweep.isZero && chord.distanceTo(mid) >= half) {
            val count = arcSegmentCount(outer.toInt(), error, sweep)
            val drawn = radius + segmentError(error) / 2
            val from = startAngle
            // The first and last lines are half as long as the rest, since they start on the arc and not outside it.
            for (i in 1 until count * 2 step 2) {
                val angle = from + sweep * i.toDouble() / (count * 2.0)
                val point = Point((center.x + drawn * angle.cos()).rounded(), (center.y + drawn * angle.sin()).rounded())
                if (point != points.last()) points.add(point)
            }
        }
        if (end != points.last()) points.add(end)
        return Polyline(points)
    }

    /** How far the lines of [toPolyline] are off, which can be less than was asked for. */
    fun segmentError(error: Int = FINE_ERROR): Double {
        val half = maxOf(1.0, error / 2.0)
        val outer = radius + width / 2.0
        if (outer < half || sweep.isZero || chord.distanceTo(mid) < half) return outer
        val count = arcSegmentCount(outer.toInt(), error, sweep)
        return cornerOvershoot(outer.toInt(), (count * Angle.FULL.degrees / abs(sweep.degrees)).toInt()).toDouble()
    }

    override fun moved(offset: Point): Arc = Arc(start + offset, mid + offset, end + offset, width)

    override fun rotated(angle: Angle, center: Point): Arc =
        Arc(start.rotated(center, angle), mid.rotated(center, angle), end.rotated(center, angle), width)

    override fun addTo(target: PolygonSet, error: Int, side: ErrorSide) = target.addArc(this, error, side)

    companion object {
        /** The error, in units, of lines that stand in for an arc on a board where nothing else is asked for. */
        const val FINE_ERROR: Int = 5000

        /** The arc about [center] from [start] that turns by [angle]. */
        fun about(center: Point, start: Point, angle: Angle, width: Int = 0): Arc {
            val from = start.toReal()
            val middle = center.toReal()
            return Arc(start, from.rotated(middle, -angle / 2.0).rounded(), from.rotated(middle, -angle).rounded(), width)
        }

        fun ofSweep(start: Point, end: Point, angle: Angle, width: Int = 0): Arc =
            Arc(start, start.rotated(arcCenter(start.toReal(), end.toReal(), angle).rounded(), -angle / 2.0), end, width)

        fun ofCenter(start: Point, end: Point, center: Point, clockwise: Boolean = false, width: Int = 0): Arc {
            val from = Angle.of(start - center).normalized()
            val to = Angle.of(end - center).normalized()
            val turn = (to - from).normalized()
            val sweep = if (clockwise) turn - Angle.FULL else turn
            return Arc(start, start.rotated(center, -sweep / 2.0), end, width)
        }

        /** The arc of [radius] that rounds the corner two segments' lines make, or null where they make none. */
        fun fillet(first: Segment, second: Segment, radius: Int, width: Int = 0): Arc? {
            val corner = first.crossing(second, ignoreEnds = true, endless = true)
            if (corner == null || first.length == 0 || second.length == 0) return null
            fun away(segment: Segment) = (segment.b - corner).let { if (it.length == 0) segment.a - corner else it }
            val toFirst = Angle.of(away(first))
            val alpha = (toFirst - Angle.of(away(second))).normalized180()
            val distance = radius.toDouble() / abs(dittotrace.maths.sin(alpha.radians / 2))
            val direction = toFirst - alpha / 2.0
            val center = Point(corner.x + (distance * direction.cos()).rounded(), corner.y + (distance * direction.sin()).rounded())
            val start = first.lineProjection(center)
            val end = second.lineProjection(center)
            val turn = (Angle.of(start - center) - Angle.of(end - center)).normalized180() / 2.0
            return Arc(start, start.rotated(center, turn), end, width)
        }
    }
}

/** This place mirrored about [center]. */
fun Point.mirrored(center: Point, flip: Flip): Point =
    if (flip == Flip.LEFT_RIGHT) Point(2 * center.x - x, y) else Point(x, 2 * center.y - y)

private const val FLAT_RADIUS = Int.MAX_VALUE / 2.0
private const val END_TOLERANCE = 8L
private const val QUARTER = 90.0
private const val QUARTERS = 4
private const val HASH_FACTOR = 31L

fun Arc.mirrored(center: Point, flip: Flip): Arc =
    Arc(start.mirrored(center, flip), mid.mirrored(center, flip), end.mirrored(center, flip), width)

fun Arc.mirrored(axis: Segment): Arc = Arc(axis.reflect(start), axis.reflect(mid), axis.reflect(end), width)
