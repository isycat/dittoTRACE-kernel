package dittotrace.geometry

import dittotrace.maths.acos
import dittotrace.maths.atan
import dittotrace.maths.atan2
import dittotrace.maths.cos
import dittotrace.maths.rounded
import dittotrace.maths.sin
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * A filled ellipse, or a thin arc of one where [startAngle] and [endAngle] are given. [majorRadius] is never the smaller
 * one, and lies in the direction of [rotation]. The angles are those of the ellipse's parameter, from that direction on.
 */
class Ellipse private constructor(
    override val center: Point,
    val majorRadius: Int,
    val minorRadius: Int,
    val rotation: Angle,
    private val ends: Pair<Angle, Angle>?,
) : Shape(),
    Curve {
    val isArc: Boolean get() = ends != null
    val startAngle: Angle get() = ends?.first ?: Angle.ZERO
    val endAngle: Angle get() = ends?.second ?: Angle.FULL
    val start: Point get() = pointAt(startAngle)
    val end: Point get() = pointAt(endAngle)

    /** How far the arc goes round. */
    val sweep: Angle get() = (endAngle - startAngle).normalized()

    override val isSolid: Boolean get() = !isArc

    private val a = majorRadius.toDouble()
    private val b = minorRadius.toDouble()
    private val sine = sin(rotation.radians)
    private val cosine = cos(rotation.radians)
    private val from = ends?.first?.radians ?: 0.0
    private val to: Double = if (ends == null) {
        TURN
    } else {
        val last = ends.second.radians
        when {
            abs(last - from) >= TURN -> from + TURN
            last < from -> last + TURN
            else -> last
        }
    }

    private fun covers(angle: Double): Boolean {
        if (!isArc) return true
        var turned = angle
        while (turned < from) turned += TURN
        while (turned >= from + TURN) turned -= TURN
        return turned <= to
    }

    /** Seen from the centre, with the longer radius along x. */
    private fun toLocal(p: Point): RealPoint {
        val dx = p.x.toDouble() - center.x
        val dy = p.y.toDouble() - center.y
        return RealPoint(dx * cosine + dy * sine, -dx * sine + dy * cosine)
    }

    private fun turned(p: RealPoint) = RealPoint(p.x * cosine - p.y * sine, p.x * sine + p.y * cosine)

    private fun toWorld(p: RealPoint): Point = turned(p).let { Point((center.x + it.x).rounded(), (center.y + it.y).rounded()) }

    private fun localAt(angle: Double) = RealPoint(a * cos(angle), b * sin(angle))

    fun pointAt(angle: Angle): Point = center + turned(localAt(angle.radians)).rounded()

    /** The parameter angle of the direction to [p]. */
    fun angleAt(p: Point): Angle = toLocal(p).let { Angle.ofRadians(atan2(it.y / b, it.x / a)) }

    /** The direction the curve goes in at [angle] as the angle grows. */
    fun directionAt(angle: Angle): Angle = turned(RealPoint(-a * angle.sin(), b * angle.cos())).let { Angle.ofRadians(atan2(it.y, it.x)) }

    override val box: Box by lazy(LazyThreadSafetyMode.PUBLICATION) {
        if (isArc) {
            arcBox()
        } else {
            val dx = ceil(sqrt(a * a * cosine * cosine + b * b * sine * sine)).toInt()
            val dy = ceil(sqrt(a * a * sine * sine + b * b * cosine * cosine)).toInt()
            Box(center.x - dx, center.y - dy, center.x + dx, center.y + dy)
        }
    }

    private fun arcBox(): Box {
        val sideways = atan2(-b * sine, a * cosine)
        val upwards = atan2(b * cosine, a * sine)
        val extremes = listOf(sideways, sideways + PI, upwards, upwards + PI).filter { covers(it) }
        val points = (extremes + from + to).map { turned(localAt(it)) }
        return Box(
            center.x + floor(points.minOf { it.x }).toInt(),
            center.y + floor(points.minOf { it.y }).toInt(),
            center.x + ceil(points.maxOf { it.x }).toInt(),
            center.y + ceil(points.maxOf { it.y }).toInt(),
        )
    }

    /** The length of the line: for a full ellipse by Ramanujan's second approximation. */
    val length: Double get() {
        if (!isArc) {
            val h = (a - b) / (a + b)
            return PI * (a + b) * (1.0 + 3.0 * h * h / (10.0 + sqrt(4.0 - 3.0 * h * h)))
        }
        return integral(from, to) {
            val s = a * sin(it)
            val c = b * cos(it)
            sqrt(s * s + c * c)
        }
    }

    override fun contains(p: Point, accuracy: Int): Boolean {
        if (isArc) return false
        val local = toLocal(p)
        val x = local.x / (a + maxOf(0, accuracy))
        val y = local.y / (b + maxOf(0, accuracy))
        return x * x + y * y < 1.0
    }

    /** How far inside or outside the full ellipse a place is: below zero inside, zero on the line. */
    private fun levelOf(local: RealPoint) = local.x * local.x / (a * a) + local.y * local.y / (b * b) - 1.0

    override fun squaredDistanceTo(p: Point, outlineOnly: Boolean): Long {
        val local = toLocal(p)
        if (!isArc && !outlineOnly && levelOf(local) <= 0.0) return 0
        return (nearestLocal(local) - local).squaredLength.toLong()
    }

    fun nearestPoint(p: Point): Point = toWorld(nearestLocal(toLocal(p)))

    private fun nearestLocal(p: RealPoint): RealPoint {
        val nearest = nearestInQuarter(abs(p.x), abs(p.y))
        val found = RealPoint(if (p.x < 0.0) -nearest.x else nearest.x, if (p.y < 0.0) -nearest.y else nearest.y)
        if (covers(atan2(found.y / b, found.x / a))) return found
        val first = localAt(startAngle.radians)
        val last = localAt(endAngle.radians)
        return if ((p - first).squaredLength <= (p - last).squaredLength) first else last
    }

    /** By bisection, after David Eberly's "Distance from a Point to an Ellipse". */
    private fun nearestToAxis(x: Double): RealPoint {
        val reach = a * a - b * b
        if (a * x >= reach) return RealPoint(a, 0.0)
        val share = a * x / reach
        return RealPoint(a * share, b * sqrt(maxOf(0.0, 1.0 - share * share)))
    }

    private fun nearestInQuarter(x: Double, y: Double): RealPoint {
        if (y == 0.0) return nearestToAxis(x)
        if (x == 0.0) return RealPoint(0.0, b)
        val u = x / a
        val v = y / b
        val level = u * u + v * v - 1.0
        if (level == 0.0) return RealPoint(x, y)
        val ratio = (a / b) * (a / b)
        val n = ratio * u
        val s = nearestRoot(ratio, n, v, isInside = level < 0.0)
        return RealPoint(ratio * x / (s + ratio), y / (s + 1.0))
    }

    /** Halves the range in which the equation of the nearest point has its one zero, until doubles have nothing between. */
    private fun nearestRoot(ratio: Double, n: Double, v: Double, isInside: Boolean): Double {
        var low = v - 1.0
        var high = if (isInside) 0.0 else sqrt(n * n + v * v) - 1.0
        var s = 0.0
        repeat(BISECTIONS) {
            s = HALF * (low + high)
            if (s == low || s == high) return s
            val first = n / (s + ratio)
            val second = v / (s + 1.0)
            val rest = first * first + second * second - 1.0
            when {
                rest > 0.0 -> low = s
                rest < 0.0 -> high = s
                else -> return s
            }
        }
        return s
    }

    override fun collides(p: Point, clearance: Int, contact: Contact?): Boolean {
        val squared = squaredDistanceTo(p)
        if (!isWithin(squared, clearance)) return false
        contact?.distance = sqrt(squared.toDouble()).rounded()
        contact?.at = p
        return true
    }

    override fun collides(segment: Segment, clearance: Int, contact: Contact?): Boolean {
        if (segment.isPoint) return collides(segment.a, clearance, contact)
        val touch = touchOf(segment)
        if (touch != null) {
            contact?.distance = 0
            contact?.at = touch
            return true
        }
        val first = toLocal(segment.a)
        val last = toLocal(segment.b)
        val along = last - first
        var least = squaredDistanceTo(segment.a, outlineOnly = true).toDouble()
        var nearest = first
        val toLast = squaredDistanceTo(segment.b, outlineOnly = true).toDouble()
        if (toLast < least) {
            least = toLast
            nearest = last
        }
        fun offer(angle: Double) {
            val p = localAt(angle)
            val on = first + along * ((p - first).dot(along) / along.squaredLength).coerceIn(0.0, 1.0)
            val squared = (p - on).squaredLength
            if (squared < least) {
                least = squared
                nearest = on
            }
        }
        // Where the ellipse runs in the direction of the segment, it can be nearest to its middle part.
        val parallel = atan2(-b * along.x, a * along.y)
        if (covers(parallel)) offer(parallel)
        if (covers(parallel + PI)) offer(parallel + PI)
        if (isArc) {
            offer(startAngle.radians)
            offer(endAngle.radians)
        }
        if (least > 0.0 && least >= clearance.toDouble() * clearance) return false
        contact?.distance = sqrt(least).rounded()
        contact?.at = toWorld(nearest)
        return true
    }

    /** A place where [segment] is in the ellipse or on its line. */
    private fun touchOf(segment: Segment): Point? {
        val first = toLocal(segment.a)
        val along = toLocal(segment.b) - first
        val square = along.x * along.x / (a * a) + along.y * along.y / (b * b)
        val linear = 2.0 * (first.x * along.x / (a * a) + first.y * along.y / (b * b))
        val level = levelOf(first)
        return when {
            !isArc && level <= 0.0 -> segment.a
            !isArc && square + linear + level <= 0.0 -> segment.b
            else -> sharesOnCurve(square, linear, level).firstNotNullOfOrNull { share ->
                val hit = first + along * share
                if (covers(atan2(hit.y / b, hit.x / a))) toWorld(hit) else null
            }
        }
    }

    /** How far along a segment it crosses the ellipse, where its level is [square]·t² + [linear]·t + [level]. */
    private fun sharesOnCurve(square: Double, linear: Double, level: Double): List<Double> {
        val rest = linear * linear - 4.0 * square * level
        if (rest < 0.0 || square <= 0.0) return emptyList()
        val root = sqrt(rest)
        return listOf((-linear - root) / (2.0 * square), (-linear + root) / (2.0 * square)).filter { it in 0.0..1.0 }
    }

    // Crossings. Every curve that is asked about is a conic, whose values along this ellipse have at most four zeros.

    /** The places where the lines cross, from left to right. */
    fun crossings(other: Ellipse): List<Point> =
        pointsWhere(conicOf(other.center, other.a, other.b, other.rotation)) { !other.isArc || other.covers(other.angleAt(it).radians) }

    fun crossings(circle: Circle): List<Point> = crossings(circle.center, circle.radius.toDouble()) { true }

    fun crossings(arc: Arc): List<Point> = crossings(arc.center, arc.radius) { arc.nearestPoint(it).distanceTo(it) <= PRECISION }

    /** With [endless] those of the whole line through [segment]. */
    fun crossings(segment: Segment, endless: Boolean = false): List<Point> {
        val start = toLocal(segment.a)
        val along = toLocal(segment.b) - start
        if (along.x == 0.0 && along.y == 0.0) return emptyList()
        val line = Conic(0.0, 0.0, 0.0, along.y, -along.x, start.y * along.x - start.x * along.y)
        return pointsWhere(line) { endless || segment.contains(it) }
    }

    private inline fun crossings(center: Point, radius: Double, isWanted: (Point) -> Boolean): List<Point> =
        if (radius <= 0.0) emptyList() else pointsWhere(conicOf(center, radius, radius, Angle.ZERO), isWanted)

    private inline fun pointsWhere(conic: Conic, isWanted: (Point) -> Boolean): List<Point> =
        anglesWhere(conic).map { pointAt(Angle.ofRadians(it)) }.filter { isWanted(it) }.distinct().sorted()

    /** xx·x² + xy·x·y + yy·y² + x·x + y·y + one = 0, seen from this ellipse. */
    private class Conic(val xx: Double, val xy: Double, val yy: Double, val x: Double, val y: Double, val one: Double)

    private fun conicOf(center: Point, radiusX: Double, radiusY: Double, rotation: Angle): Conic {
        val turn = this.rotation.radians - rotation.radians
        val cd = cos(turn)
        val sd = sin(turn)
        val cr = cos(rotation.radians)
        val sr = sin(rotation.radians)
        val wx = this.center.x.toDouble() - center.x
        val wy = this.center.y.toDouble() - center.y
        val dx = wx * cr + wy * sr
        val dy = -wx * sr + wy * cr
        val p = 1.0 / (radiusX * radiusX)
        val q = 1.0 / (radiusY * radiusY)
        return Conic(
            xx = p * cd * cd + q * sd * sd,
            xy = 2.0 * sd * cd * (q - p),
            yy = p * sd * sd + q * cd * cd,
            x = 2.0 * (p * dx * cd + q * dy * sd),
            y = 2.0 * (q * dy * cd - p * dx * sd),
            one = p * dx * dx + q * dy * dy - 1.0,
        )
    }

    /** The parameter angles, within the arc, where [conic] is zero. */
    private fun anglesWhere(conic: Conic): List<Double> {
        val xx = conic.xx * a * a
        val xy = conic.xy * a * b
        val yy = conic.yy * b * b
        val x = conic.x * a
        val y = conic.y * b
        // By the tangent of half the angle this is a polynomial of degree 4. The tangent has no value at half a turn, so
        // that angle is tried besides.
        val k4 = xx - x + conic.one
        val k3 = 2.0 * (y - xy)
        val k2 = 2.0 * (conic.one - xx) + 4.0 * yy
        val k1 = 2.0 * (xy + y)
        val k0 = xx + x + conic.one
        val scale = maxOf(maxOf(abs(k4), abs(k3), abs(k2)), abs(k1), abs(k0))
        if (scale == 0.0) return emptyList()
        fun value(angle: Double): Double {
            val c = cos(angle)
            val s = sin(angle)
            return xx * c * c + xy * c * s + yy * s * s + x * c + y * s + conic.one
        }
        fun slope(angle: Double): Double {
            val c = cos(angle)
            val s = sin(angle)
            return 2.0 * (yy - xx) * c * s + xy * (c * c - s * s) - x * s + y * c
        }

        // The polynomial is inexact where its zeros are large, so the last digits come from the equation itself.
        fun refined(start: Double): Double {
            var angle = start
            repeat(REFINEMENTS) {
                val steepness = slope(angle)
                if (steepness == 0.0) return angle
                val change = value(angle) / steepness
                angle -= change
                if (abs(change) < SMALLEST_CHANGE) return angle
            }
            return angle
        }
        val zeros = quarticZeros(k4 / scale, k3 / scale, k2 / scale, k1 / scale, k0 / scale).map { 2.0 * atan(it) } + PI
        return zeros.map { refined(it) }.filter { abs(value(it)) <= scale * ZERO_TOLERANCE && covers(it) }
    }

    /** The straight lines that stand in for this ellipse, with their ends on it. */
    fun toPolyline(error: Int): Polyline {
        val limit = maxOf(1, error).toDouble().let { it * it }
        val points = PointList()
        fun at(angle: Double) = turned(localAt(angle)).let { Point((center.x + it.x).rounded(), (center.y + it.y).rounded()) }
        fun add(p: Point) {
            if (points.isEmpty() || points.last() != p) points.add(p)
        }
        fun split(from: Double, first: Point, to: Double, last: Point, depth: Int) {
            val middle = HALF * (from + to)
            val p = at(middle)
            val dx = p.x - HALF * (first.x.toDouble() + last.x)
            val dy = p.y - HALF * (first.y.toDouble() + last.y)
            if (depth == 0 || dx * dx + dy * dy <= limit) {
                add(last)
                return
            }
            split(from, first, middle, p, depth - 1)
            split(middle, p, to, last, depth - 1)
        }
        val first = at(from)
        add(first)
        split(from, first, to, at(to), MOST_SPLITS)
        if (isArc) return Polyline(points)
        if (points.size > 1 && points.first() == points.last()) points.removeLast()
        return Polyline(points, closed = true)
    }

    override fun moved(offset: Point): Ellipse = Ellipse(center + offset, majorRadius, minorRadius, rotation, ends)

    override fun rotated(angle: Angle, center: Point): Ellipse =
        Ellipse(this.center.rotated(center, angle), majorRadius, minorRadius, rotation - angle, ends)

    fun mirrored(center: Point, flip: Flip): Ellipse {
        val turned = ends?.let { (first, last) ->
            if (flip == Flip.LEFT_RIGHT) Angle.HALF - last to Angle.HALF - first else -last to -first
        }
        return Ellipse(this.center.mirrored(center, flip), majorRadius, minorRadius, -rotation, turned)
    }

    override fun addTo(target: PolygonSet, error: Int, side: ErrorSide) {
        if (!isArc) target.addOutline(toPolyline(error))
    }

    override fun equals(other: Any?): Boolean = other is Ellipse && center == other.center && majorRadius == other.majorRadius &&
        minorRadius == other.minorRadius && rotation == other.rotation && ends == other.ends

    override fun hashCode(): Int = (center.packed * HASH_FACTOR + majorRadius).hashCode() + minorRadius

    override fun toString(): String =
        "ellipse $center $majorRadius by $minorRadius at $rotation" + if (isArc) " from $startAngle to $endAngle" else ""

    companion object {
        fun of(center: Point, majorRadius: Int, minorRadius: Int, rotation: Angle): Ellipse =
            ordered(center, majorRadius, minorRadius, rotation, null)

        /** The part of an ellipse between two angles, [ends]. */
        fun arc(center: Point, majorRadius: Int, minorRadius: Int, rotation: Angle, ends: Pair<Angle, Angle>): Ellipse =
            ordered(center, majorRadius, minorRadius, rotation, ends)

        /** The ellipse whose longer radius is the arrow [major], and whose other one is [ratio] times that. */
        fun of(center: Point, major: Point, ratio: Double): Ellipse =
            of(center, major.length, (major.length * ratio).toInt(), directionOf(major))

        fun arc(center: Point, major: Point, ratio: Double, start: Angle, end: Angle): Ellipse =
            arc(center, major.length, (major.length * ratio).toInt(), directionOf(major), start to end)

        private fun directionOf(p: Point) = Angle.arctan2(p.y.toDouble(), p.x.toDouble())

        private fun ordered(center: Point, first: Int, second: Int, rotation: Angle, ends: Pair<Angle, Angle>?): Ellipse {
            val major = maxOf(1, first)
            val minor = maxOf(1, second)
            if (major >= minor) return Ellipse(center, major, minor, rotation, ends)
            val turned = ends?.let { (start, end) -> start - Angle.QUARTER to end - Angle.QUARTER }
            return Ellipse(center, minor, major, rotation + Angle.QUARTER, turned)
        }

        private const val TURN = 2.0 * PI
        private const val BISECTIONS = 64
        private const val REFINEMENTS = 8
        private const val SMALLEST_CHANGE = 1e-15
        private const val ZERO_TOLERANCE = 1e-9
        private const val PRECISION = 4
        private const val MOST_SPLITS = 20
        private const val HASH_FACTOR = 31L
    }
}

private fun maxOf(a: Double, b: Double, c: Double): Double = kotlin.math.max(a, kotlin.math.max(b, c))

/** The integral of [f] by Simpson's rule, in steps as small as it takes. */
private fun integral(from: Double, to: Double, f: (Double) -> Double): Double {
    fun part(a: Double, b: Double, tolerance: Double, whole: Double, fa: Double, fb: Double, fm: Double, depth: Int): Double {
        val m = HALF * (a + b)
        val leftValue = f(HALF * (a + m))
        val rightValue = f(HALF * (m + b))
        val left = (m - a) * (fa + 4.0 * leftValue + fm) / 6.0
        val right = (b - m) * (fm + 4.0 * rightValue + fb) / 6.0
        val change = left + right - whole
        if (depth <= 0 || abs(change) < HALVING_GAIN * tolerance) return left + right + change / HALVING_GAIN
        return part(a, m, HALF * tolerance, left, fa, fm, leftValue, depth - 1) +
            part(m, b, HALF * tolerance, right, fm, fb, rightValue, depth - 1)
    }
    val fa = f(from)
    val fb = f(to)
    val fm = f(HALF * (from + to))
    val whole = (to - from) * (fa + 4.0 * fm + fb) / 6.0
    return part(from, to, INTEGRAL_TOLERANCE, whole, fa, fb, fm, MOST_HALVINGS)
}

private fun quadraticZeros(a: Double, b: Double, c: Double): List<Double> {
    if (abs(a) < NO_FACTOR) return if (abs(b) >= NO_FACTOR) listOf(-c / b) else emptyList()
    val rest = b * b - 4.0 * a * c
    if (rest < 0.0) return emptyList()
    val root = sqrt(rest)
    val q = -HALF * (b + if (b >= 0.0) root else -root)
    return if (abs(q) >= NO_FACTOR) listOf(q / a, c / q) else listOf(q / a)
}

private fun cubicZeros(a3: Double, a2: Double, a1: Double, a0: Double): List<Double> {
    if (abs(a3) < NO_FACTOR) return quadraticZeros(a2, a1, a0)
    val b = a2 / a3
    val c = a1 / a3
    val d = a0 / a3
    val shift = b / 3.0
    val p = c - b * b / 3.0
    val q = 2.0 * b * b * b / 27.0 - b * c / 3.0 + d
    val rest = q * q / 4.0 + p * p * p / 27.0
    if (abs(p) < NO_FACTOR && abs(q) < NO_FACTOR) return listOf(-shift)
    if (rest > 0.0) {
        val root = sqrt(rest)
        return listOf(cbrt(-q / 2.0 + root) + cbrt(-q / 2.0 - root) - shift)
    }
    val r = 2.0 * sqrt(-p / 3.0)
    val angle = acos((3.0 * q / (p * r)).coerceIn(-1.0, 1.0)) / 3.0
    return List(CUBIC_ZEROS) {
        val turned = angle - 2.0 * PI * it / 3.0
        r * cos(turned) - shift
    }
}

private fun quarticZeros(a4: Double, a3: Double, a2: Double, a1: Double, a0: Double): List<Double> {
    if (abs(a4) < NO_FACTOR) return cubicZeros(a3, a2, a1, a0)
    val b = a3 / a4
    val c = a2 / a4
    val d = a1 / a4
    val e = a0 / a4
    val shift = b / 4.0
    val p = c - 3.0 * b * b / 8.0
    val q = d - b * c / 2.0 + b * b * b / 8.0
    val r = e - b * d / 4.0 + b * b * c / 16.0 - 3.0 * b * b * b * b / 256.0
    if (abs(q) < NO_FACTOR) {
        return quadraticZeros(1.0, p, r).filter { it >= 0.0 }.flatMap { listOf(sqrt(it) - shift, -sqrt(it) - shift) }
    }
    val square = cubicZeros(1.0, 2.0 * p, p * p - 4.0 * r, -q * q).max()
    if (square <= 0.0) return emptyList()
    val alpha = sqrt(square)
    val beta = (p + square - q / alpha) / 2.0
    val gamma = (p + square + q / alpha) / 2.0
    return (quadraticZeros(1.0, alpha, beta) + quadraticZeros(1.0, -alpha, gamma)).map { it - shift }
}

private const val NO_FACTOR = 1e-12

/** Simpson's rule on two halves is this much closer than on the whole. */
private const val HALVING_GAIN = 15.0
private const val INTEGRAL_TOLERANCE = 1e-9
private const val MOST_HALVINGS = 20
private const val CUBIC_ZEROS = 3
