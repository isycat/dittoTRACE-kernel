package dittotrace.snapping

import dittotrace.geometry.Circle
import dittotrace.geometry.Curve
import dittotrace.geometry.Line
import dittotrace.geometry.Point
import dittotrace.geometry.Ray
import dittotrace.geometry.RealPoint
import dittotrace.geometry.Segment
import dittotrace.geometry.meetings
import dittotrace.geometry.nearestOnLine
import dittotrace.geometry.rounded
import dittotrace.geometry.squaredDistanceTo
import dittotrace.geometry.toReal
import kotlin.math.abs
import kotlin.math.sqrt

/** The place nearest to [from] that is in all of [places] at once, or null where there is none. */
fun meetingPlace(from: Point, places: List<SnapPlace>): SnapResult? {
    val equations = places.flatMap(::equationsOf)
    if (equations.any { it.a == 0.0 && it.b == 0.0 }) return null
    val first = equations.firstOrNull()
    val second = equations.firstOrNull { abs(first!!.crossWith(it)) > PARALLEL }
    val bends = places.mapNotNull { place -> (place as? SnapPlace.On)?.curve?.takeUnless(Curve::isStraight) }
    val (at, freedom) = (
        if (second == null && bends.isNotEmpty()) {
            meetingOnBends(from, first, bends)
        } else {
            meetingOfLines(from, first, second)
        }
        ) ?: return null
    return if (places.all { it.isMetBy(at) }) SnapResult(SnapResult.Status.OK, at, freedom) else null
}

/** The nearest point where the first of [bends] meets the line [first], or the other bend if there is no line. */
private fun meetingOnBends(from: Point, first: Equation?, bends: List<Curve>): Pair<Point, Int>? {
    if (first == null && bends.size == 1) return bends[0].nearestOnLine(from) to 1
    val meetings = if (first == null) bends[0].meetings(bends[1]) else bends[0].crossings(first.line())
    return meetings.minWithOrNull(compareBy({ it.squaredDistanceTo(from) }, { it.x }, { it.y }))?.let { it to 0 }
}

private fun meetingOfLines(from: Point, first: Equation?, second: Equation?): Pair<Point, Int>? {
    val (exact, freedom) = when {
        first == null -> from.toReal() to 2
        second == null -> first.nearestTo(from) to 1
        else -> first.meeting(second) to 0
    }
    return if (exact.isInRange()) exact.rounded() to freedom else null
}

/** Whether [p] is in this place: exactly where that is a point or a coordinate, and to within two units on a line or a curve. */
fun SnapPlace.isMetBy(p: Point): Boolean = equationsOf(this).all { it.isMetBy(p) } && (this !is SnapPlace.On || curve.isMetBy(p))

private const val PARALLEL = 1e-12

/** How far from a line or a curve the rounded point may lie. */
private const val TOLERANCE = 2.0

private const val LINE_LENGTH = 1_000_000.0

internal val Curve.isStraight: Boolean get() = this is Segment || this is Line || this is Ray

/** The line a·x + b·y = c. Only one along an axis can be met exactly. */
private class Equation(val a: Double, val b: Double, val c: Double, val isExact: Boolean) {
    fun crossWith(other: Equation): Double = a * other.b - other.a * b

    fun meeting(other: Equation): RealPoint {
        val cross = crossWith(other)
        return RealPoint((c * other.b - other.c * b) / cross, (a * other.c - other.a * c) / cross)
    }

    fun nearestTo(p: Point): RealPoint {
        val delta = (c - a * p.x - b * p.y) / (a * a + b * b)
        return RealPoint(p.x + delta * a, p.y + delta * b)
    }

    fun line(): Line {
        val start = if (abs(a) > abs(b)) RealPoint(c / a, 0.0) else RealPoint(0.0, c / b)
        val direction = RealPoint(b, -a).let { it * (LINE_LENGTH / it.length) }
        return Line(start.rounded(), (start + direction).rounded())
    }

    fun isMetBy(p: Point): Boolean {
        val miss = abs(a * p.x + b * p.y - c)
        return if (isExact) miss == 0.0 else miss / sqrt(a * a + b * b) <= TOLERANCE
    }
}

private fun equationsOf(place: SnapPlace): List<Equation> = when (place) {
    is SnapPlace.At -> listOf(x(place.point.x), y(place.point.y))
    is SnapPlace.AtX -> listOf(x(place.x))
    is SnapPlace.AtY -> listOf(y(place.y))
    is SnapPlace.Along -> listOf(along(place.through, place.direction))
    is SnapPlace.On -> when (val curve = place.curve) {
        is Segment -> listOf(along(curve.a, (curve.b - curve.a).toReal()))
        is Line -> listOf(along(curve.through.a, (curve.through.b - curve.through.a).toReal()))
        is Ray -> listOf(along(curve.start, (curve.through - curve.start).toReal()))
        else -> emptyList()
    }
}

/** Where the curve crosses the line. A circle is worked out to the unit, however small it is or however nearly the line misses it. */
private fun Curve.crossings(line: Line): List<Point> {
    if (this !is Circle) return meetings(line)
    val start = line.through.a.toReal()
    val direction = line.through.b.toReal() - start
    val foot = start + direction * ((center.toReal() - start).dot(direction) / direction.squaredLength)
    val rest = radius.toDouble() * radius - (foot - center.toReal()).squaredLength
    if (rest < 0) return emptyList()
    val half = direction * sqrt(rest / direction.squaredLength)
    return listOf((foot + half).rounded(), (foot - half).rounded())
}

private fun x(value: Int) = Equation(1.0, 0.0, value.toDouble(), isExact = true)

private fun y(value: Int) = Equation(0.0, 1.0, value.toDouble(), isExact = true)

private fun along(through: Point, direction: RealPoint) =
    Equation(-direction.y, direction.x, -direction.y * through.x + direction.x * through.y, isExact = false)

private fun RealPoint.isInRange() = abs(x) <= Int.MAX_VALUE && abs(y) <= Int.MAX_VALUE

private fun Curve.isMetBy(p: Point): Boolean {
    if (nearestOnLine(p).squaredDistanceTo(p) > TOLERANCE * TOLERANCE) return false
    return this !is Segment || (b - a).let { side -> (p - a).dot(side) in 0..side.dot(side) }
}
