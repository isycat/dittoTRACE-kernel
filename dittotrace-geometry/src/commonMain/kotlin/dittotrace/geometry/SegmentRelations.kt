package dittotrace.geometry

import kotlin.math.abs

private const val CONTAINS_TOLERANCE = 3

fun Segment.contains(p: Point, squaredTolerance: Int = CONTAINS_TOLERANCE): Boolean = squaredDistanceTo(p) <= squaredTolerance

fun Segment.contains(other: Segment): Boolean = if (other.isPoint) {
    contains(other.a)
} else {
    isInLineWith(other) && contains(other.a) && contains(other.b)
}

/** Whether both ends of [other] are on this line, to within rounding. */
fun Segment.isInLineWith(other: Segment): Boolean {
    val line = LineCoefficients(this)
    return abs(line.at(other.a)) <= 1 && abs(line.at(other.b)) <= 1
}

fun Segment.isNearlyInLineWith(other: Segment, tolerance: Int = 1): Boolean {
    val squared = tolerance.toLong() * tolerance
    return lineGaps(other) { first, second -> abs(first) <= squared && abs(second) <= squared }
}

fun Segment.isNearlyParallelTo(other: Segment, tolerance: Int = 1): Boolean =
    lineGaps(other) { first, second -> abs(first - second) <= tolerance.toLong() * tolerance }

fun Segment.isNearlyPerpendicularTo(other: Segment): Boolean = other.isNearlyParallelTo(perpendicularThrough(a))

/** Whether the segments lie on one line and share more than an end. */
fun Segment.overlaps(other: Segment): Boolean {
    if (other.isPoint) return a != other.a && b != other.a && contains(other.a)
    return isInLineWith(other) && (contains(other.a) || contains(other.b) || other.contains(a) || other.contains(b))
}

fun Segment.nearlyOverlaps(other: Segment, tolerance: Int = CONTAINS_TOLERANCE): Boolean {
    if (isPoint) return other.a != a && other.b != a && other.contains(a, tolerance)
    return other.isNearlyInLineWith(this, tolerance) &&
        (other.contains(a, tolerance) || other.contains(b, tolerance) || contains(other.a, tolerance) || contains(other.b, tolerance))
}

fun Segment.angleTo(other: Segment): Angle {
    val mine = Angle.of(a - b).normalized180()
    val its = Angle.of(other.a - other.b).normalized180()
    return abs((mine - its).normalized180())
}
