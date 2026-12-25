package dittotrace.geometry

import dittotrace.maths.fusedMultiplyAdd
import dittotrace.maths.hypot
import kotlin.math.abs
import kotlin.math.sqrt

/** An arc found from what is known of it. [center] and [radius] are more exact than what follows from the three points. */
class ArcSolution(val arc: Arc, val center: RealPoint, val radius: Double)

/** The point nearest to [p] that is as far from [start] as from [end]. */
fun onBisector(start: Point, end: Point, p: Point): Point {
    val chord = Chord.of(start, end) ?: return p
    return chord.at((p.toReal() - chord.middle).dot(chord.normal)).fitting() ?: p
}

/** The arc from [start] to [end] through [through], or null where they are in line. */
fun arcThrough(start: Point, through: Point, end: Point): ArcSolution? {
    val b = end.toReal() - start.toReal()
    val c = through.toReal() - start.toReal()
    val d = exactCross(b, c)
    if (d == 0.0) return null
    val toCenter = RealPoint(
        (c.y * b.squaredLength - b.y * c.squaredLength) / (2.0 * d),
        (b.x * c.squaredLength - c.x * b.squaredLength) / (2.0 * d),
    )
    val height = (-toCenter.x * b.y + toCenter.y * b.x) / b.length
    return Chord.of(start, end)?.arc(if (d > 0.0) 1.0 else -1.0, height, toCenter.length)
}

/** The arc whose middle is dragged to [cursor]. */
fun arcWithMiddleAt(start: Point, end: Point, cursor: Point): ArcSolution? {
    val middle = onBisector(start, end, cursor)
    // The circle goes through that point exactly, so it stays the middle.
    return arcThrough(start, middle, end)?.let { ArcSolution(Arc(start, middle, end), it.center, it.radius) }
}

/** The arc whose centre is dragged to [cursor]: of the two around it, the longer one or the shorter one. */
fun arcWithCenterAt(start: Point, end: Point, cursor: Point, isLong: Boolean): ArcSolution? {
    val chord = Chord.of(start, end) ?: return null
    val height = (cursor.toReal() - chord.middle).dot(chord.normal)
    val towardsCenter = if (height < 0.0) -1.0 else 1.0
    return chord.arc(if (isLong) towardsCenter else -towardsCenter, height, hypot(chord.length * HALF, height))
}

/** The arc that leaves [start] in the direction of [tangent] and ends at [end], or null where that is a straight line. */
fun arcWithTangent(start: Point, tangent: RealPoint, end: Point): ArcSolution? {
    val length = tangent.length
    val chord = Chord.of(start, end)
    if (chord == null || length <= 0.0 || !length.isFinite()) return null
    val direction = tangent / length
    val cross = exactCross(chord.offset, direction)
    if (cross == 0.0) return null
    val toCenter = -chord.offset.squaredLength / (2.0 * cross)
    val height = toCenter * direction.perpendicular.dot(chord.normal)
    return chord.arc(if (cross > 0.0) 1.0 else -1.0, height, abs(toCenter))
}

private class Chord private constructor(private val start: Point, private val end: Point, val offset: RealPoint) {
    val length = sqrt(offset.squaredLength)
    val normal = offset.perpendicular / length
    val middle = RealPoint((start.x.toDouble() + end.x) * 0.5, (start.y.toDouble() + end.y) * 0.5)

    fun at(height: Double): RealPoint = middle + normal * height

    /** The arc that bulges to one [side], its centre [centerHeight] along the normal. */
    fun arc(side: Double, centerHeight: Double, radius: Double): ArcSolution? {
        if (!radius.isFinite() || radius <= 0.0) return null
        val half = length * 0.5
        val whole = radius + abs(centerHeight)
        // The radius less the distance to the centre loses its digits on shallow arcs, this quotient does not.
        val height = if (side * centerHeight <= 0.0) half * half / whole else whole
        val mid = at(side * height).fitting() ?: return null
        if (exactCross(offset, mid.toReal() - start.toReal()) == 0.0) return null
        return ArcSolution(Arc(start, mid, end), at(centerHeight), radius)
    }

    companion object {
        fun of(start: Point, end: Point): Chord? = if (start == end) null else Chord(start, end, end.toReal() - start.toReal())
    }
}

/** The cross product with its rounding error taken off, for points far away and almost in line. */
private fun exactCross(a: RealPoint, b: RealPoint): Double {
    val product = a.y * b.x
    val error = fusedMultiplyAdd(a.y, b.x, -product)
    return fusedMultiplyAdd(a.x, b.y, -product) - error
}

/** This point in whole units, or null where it is too far away for them. */
private fun RealPoint.fitting(): Point? = if (abs(x) < Int.MAX_VALUE && abs(y) < Int.MAX_VALUE) rounded() else null
