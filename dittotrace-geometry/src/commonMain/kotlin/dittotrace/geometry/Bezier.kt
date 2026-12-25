package dittotrace.geometry

import dittotrace.maths.cos
import dittotrace.maths.hypot
import dittotrace.maths.sin
import dittotrace.maths.tan
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/** A cubic Bezier curve. */
data class Bezier(val start: RealPoint, val firstControl: RealPoint, val secondControl: RealPoint, val end: RealPoint) {
    constructor(start: Point, firstControl: Point, secondControl: Point, end: Point) :
        this(start.toReal(), firstControl.toReal(), secondControl.toReal(), end.toReal())

    /** The point at [t]: 0 is the start and 1 the end. */
    fun at(t: Double): RealPoint {
        val rest = 1.0 - t
        val firstShare = 3.0 * t * rest * rest
        val secondShare = 3.0 * t * t * rest
        return start * (rest * rest * rest) + firstControl * firstShare + secondControl * secondShare + end * (t * t * t)
    }

    fun split(t: Double): Pair<Bezier, Bezier> {
        fun between(a: RealPoint, b: RealPoint) = a + (b - a) * t
        val first = between(start, firstControl)
        val middle = between(firstControl, secondControl)
        val second = between(first, middle)
        val last = between(secondControl, end)
        val beforeLast = between(middle, last)
        val shared = between(second, beforeLast)
        return Bezier(start, first, second, shared) to Bezier(shared, beforeLast, last, end)
    }

    /** The part between [from] and [to], both of them from 0 to 1. */
    fun part(from: Double, to: Double): Bezier = when {
        from >= 1.0 -> split(from).second
        else -> split(from).second.split((to - from) / (1.0 - from)).first
    }

    /** The length of the curve from its start to [to]. */
    fun length(to: Double = 1.0): Double {
        val half = to / 2.0
        var sum = 0.0
        for (i in LENGTH_PLACES.indices) {
            val offset = half * LENGTH_PLACES[i]
            sum += LENGTH_WEIGHTS[i] * (speed(half - offset) + speed(half + offset))
        }
        return half * sum
    }

    private fun speed(t: Double): Double {
        val rest = 1.0 - t
        val change = (firstControl - start) * (3.0 * rest * rest) + (secondControl - firstControl) * (6.0 * rest * t) +
            (end - secondControl) * (3.0 * t * t)
        return change.length
    }

    /** Where the curve has gone [distance] of its [total] length. */
    fun parameterAt(distance: Double, total: Double = length()): Double {
        if (distance <= 0.0) return 0.0
        if (distance >= total) return 1.0
        var low = 0.0
        var high = 1.0
        repeat(LENGTH_STEPS) {
            val middle = (low + high) / 2.0
            if (length(middle) < distance) low = middle else high = middle
        }
        return (low + high) / 2.0
    }

    /** The box of the curve itself, not of its controls. */
    val box: Box get() {
        val turns = turnsOf(start.x, firstControl.x, secondControl.x, end.x) + turnsOf(start.y, firstControl.y, secondControl.y, end.y)
        var box = Box.ofCorners(start.rounded(), end.rounded())
        for (t in turns) if (t > 0.0 && t < 1.0) box = box.merged(at(t).rounded())
        return box
    }

    /** Corners of straight lines that stay within [error] of the curve. */
    fun toPoints(error: Double): List<RealPoint> {
        val points = mutableListOf(start)
        if (!isNaN) addPieces(points, if (error > 0.0) error else COARSE_ERROR)
        return points
    }

    private fun addPieces(points: MutableList<RealPoint>, error: Double) {
        val bends = if (bendsOneWay) emptyList() else inflections()
        if (bends.isEmpty()) return addByParabolas(points, error)
        val (before, rest) = split(bends.first())
        before.addByParabolas(points, error)
        if (bends.size == 1) return rest.addByParabolas(points, error)
        val (middle, after) = rest.split((bends[1] - bends[0]) / (1.0 - bends[0]))
        middle.addByHalves(points, error)
        after.addByParabolas(points, error)
    }

    private fun addPieces(points: MutableList<RealPoint>, error: Double, bends: List<Double>) {
        if (bends.isEmpty()) return addByParabolas(points, error)
        val (before, rest) = split(bends.first())
        before.addByParabolas(points, error)
        if (bends.size == 1) return rest.addByParabolas(points, error)
        val (middle, after) = rest.split((bends[1] - bends[0]) / (1.0 - bends[0]))
        middle.addByHalves(points, error)
        after.addByParabolas(points, error)
    }

    fun toPoints(error: Int): PointList = PointList.of(toPoints(error.toDouble()).map { it.rounded() })

    private val isNaN: Boolean get() = listOf(start, firstControl, secondControl, end).any { it.x.isNaN() || it.y.isNaN() }

    private fun isFlat(error: Double): Boolean {
        val chord = end - start
        val first = chord.cross(firstControl - start)
        val second = chord.cross(secondControl - start)
        val scale = 1.0 / chord.squaredLength
        // How far a curve gets towards its control points, both on one side of the chord or on two.
        val share = if (first * second > 0.0) 3.0 / 4.0 else 4.0 / 9.0
        val limit = error * error
        return first * first * scale * (share * share) <= limit && second * second * scale * (share * share) <= limit
    }

    /** Whether the curve surely has no inflection points. */
    private val bendsOneWay: Boolean get() {
        val first = firstControl - start
        val middle = secondControl - firstControl
        val last = end - secondControl
        val turn = first.cross(middle)
        return when {
            turn * middle.cross(last) < 0.0 -> false
            turn * first.cross(last) > 0.0 -> true
            else -> (first.dot(middle) > 0.0) != (middle.dot(last) > 0.0)
        }
    }

    /** Where between the ends the curve changes from turning one way to the other: up to two places. */
    private fun inflections(): List<Double> {
        val cubic = end - start + (firstControl - secondControl) * 3.0
        val square = (start - firstControl * 2.0 + secondControl) * 3.0
        val linear = (firstControl - start) * 3.0
        val a = 3 * cubic.cross(square)
        val b = 3 * cubic.cross(linear)
        val c = square.cross(linear)
        val discriminant = b * b - 4 * a * c
        if (!(discriminant >= 0.0) || a == 0.0) return emptyList()
        val root = sqrt(discriminant)
        val found = listOf((-b + root) / (2 * a), (-b - root) / (2 * a)).filter { it > 0.0 && it < 1.0 }.sorted()
        return if (found.size == 2 && found[1] - found[0] <= LEAST_GAP) found.take(1) else found
    }

    private fun addByHalves(points: MutableList<RealPoint>, error: Double) {
        val waiting = ArrayDeque(listOf(this))
        while (waiting.isNotEmpty()) {
            val curve = waiting.removeLast()
            when {
                curve.start == curve.end -> Unit
                curve.isFlat(error) -> points.add(curve.end)
                else -> {
                    val (first, second) = curve.split(HALF)
                    waiting.addLast(second)
                    waiting.addLast(first)
                }
            }
        }
    }

    /** Takes pieces off the start that are as long as [error] allows, which a parabola through the curve tells. */
    private fun addByParabolas(points: MutableList<RealPoint>, error: Double) {
        var rest = this
        while (true) {
            if (rest.isFlat(error)) {
                points.add(rest.end)
                return
            }
            val deviation = rest.secondControlDeviation
            val t = 2 * sqrt(error / (3.0 * deviation))
            if (deviation == 0.0 || !(t <= 1.0)) {
                rest.addByHalves(points, error)
                return
            }
            val (first, second) = rest.split(t)
            if (first.isFlat(error)) points.add(first.end) else first.addByHalves(points, error)
            rest = second
        }
    }

    /** How far the second control point is off the line from the start to the first one. */
    private val secondControlDeviation: Double get() {
        val direction = firstControl - start
        if (direction.squaredLength < LEAST_SQUARED_LENGTH) return 0.0
        return abs(direction.cross(secondControl - start)) / sqrt(direction.squaredLength)
    }

    private companion object {
        const val COARSE_ERROR = 10.0
        const val LEAST_GAP = 0.00001
        const val LEAST_SQUARED_LENGTH = 1e-6
    }
}

/** A Bezier curve with one control point. */
data class QuadraticBezier(val start: RealPoint, val control: RealPoint, val end: RealPoint) {
    fun at(t: Double): RealPoint {
        val rest = 1.0 - t
        return start * (rest * rest) + control * (2.0 * rest * t) + end * (t * t)
    }

    /**
     * Corners of straight lines that stay within [error] of the curve. The curve is a piece of a parabola, on which the
     * integral of the square root of the curvature spreads them evenly.
     */
    fun toPoints(error: Double): List<RealPoint> {
        val bend = control * 2.0 - start - end
        val chord = end - start
        val cross = chord.cross(bend)
        val from = (control - start).dot(bend) / cross
        val to = (end - control).dot(bend) / cross
        val scale = abs(cross) / (hypot(bend.x, bend.y) * abs(to - from))
        val first = integral(from)
        val last = integral(to)
        val pieces = 0.5 * abs(last - first) * sqrt(scale / error)
        // On a straight line there is no parabola to go by.
        if (!pieces.isFinite()) return listOf(start, end)
        val count = ceil(pieces).toInt()
        val low = inverseIntegral(first)
        val high = inverseIntegral(last)
        val points = mutableListOf(start)
        for (i in 1 until count) points.add(at((inverseIntegral(first + (last - first) * i / count) - low) / (high - low)))
        points.add(end)
        return points
    }

    private fun integral(x: Double): Double {
        val fourth = INTEGRAL_FACTOR * INTEGRAL_FACTOR * INTEGRAL_FACTOR * INTEGRAL_FACTOR
        return x / (1.0 - INTEGRAL_FACTOR + sqrt(sqrt(fourth + x * x * QUARTER)))
    }

    private fun inverseIntegral(x: Double) = x * (1.0 - INVERSE_FACTOR + sqrt(INVERSE_FACTOR * INVERSE_FACTOR + QUARTER * x * x))

    private companion object {
        const val INTEGRAL_FACTOR = 0.6744897501960817
        const val INVERSE_FACTOR = 0.39538816
        const val QUARTER = 0.25
    }
}

/** Bezier curves that follow the ellipse, one for each quarter turn or less. */
fun Ellipse.toBeziers(): List<Bezier> = ellipseBeziers(
    center.toReal(),
    majorRadius.toDouble(),
    minorRadius.toDouble(),
    rotation,
    startAngle,
    endAngle,
)

/** Bezier curves that follow an ellipse from its [start] to its [end] angle, which are measured from its long axis. */
fun ellipseBeziers(
    center: RealPoint,
    majorRadius: Double,
    minorRadius: Double,
    rotation: Angle,
    start: Angle = Angle.ZERO,
    end: Angle = Angle.FULL,
): List<Bezier> {
    val turn = (start - end).let { if (it >= Angle.ZERO) it - Angle.FULL else it }
    val count = ceil(abs(turn.radians / (PI / 2))).toInt()
    val step = turn.radians / count
    val reach = 4.0 / 3.0 * tan(step / 4)
    val endPoint = RealPoint(cos(step), sin(step))
    val control = RealPoint(endPoint.x + reach * endPoint.y, endPoint.y - reach * endPoint.x)
    return List(count) { i ->
        fun placed(p: RealPoint): RealPoint {
            val onCircle = p.rotated(-Angle.ofRadians(i * step - start.radians))
            return RealPoint(onCircle.x * majorRadius, onCircle.y * minorRadius).rotated(-rotation) + center
        }
        Bezier(placed(RealPoint(1.0, 0.0)), placed(RealPoint(1.0, reach)), placed(control), placed(endPoint))
    }
}

/** Where a curve in one dimension turns back. */
private fun turnsOf(a: Double, b: Double, c: Double, d: Double): List<Double> {
    val square = d - a + 3.0 * (b - c)
    val line = 2.0 * (a - 2.0 * b + c)
    val rest = b - a
    if (square == 0.0) return if (line == 0.0) emptyList() else listOf(-rest / line)
    val inside = line * line - 4.0 * square * rest
    if (inside < 0.0) return emptyList()
    val sum = -(line + if (line >= 0.0) sqrt(inside) else -sqrt(inside)) / 2.0
    return if (sum == 0.0) listOf(0.0) else listOf(sum / square, rest / sum)
}

private const val LENGTH_STEPS = 24

/** The places and weights of a Gauss-Legendre sum of 16 parts, one half of it. */
private val LENGTH_PLACES = doubleArrayOf(
    0.0950125098376374,
    0.2816035507792590,
    0.4580167776572274,
    0.6178762444026438,
    0.7554044083550030,
    0.8656312023878318,
    0.9445750230732326,
    0.9894009349916499,
)
private val LENGTH_WEIGHTS = doubleArrayOf(
    0.1894506104550685,
    0.1826034150449236,
    0.1691565193950025,
    0.1495959888165767,
    0.1246289712555339,
    0.0951585116824928,
    0.0622535239386479,
    0.0271524594117541,
)
