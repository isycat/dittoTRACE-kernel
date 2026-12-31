package dittotrace.geometry

import dittotrace.maths.Int128
import dittotrace.maths.fusedMultiplyAdd
import dittotrace.maths.rounded
import kotlin.math.abs
import kotlin.math.floor

/**
 * The centre of the circle through three points, for whole coordinates. Where there is no such circle it is a stand-in:
 * the middle of the points where two of them meet, and a point as far off as the coordinates go where they are in line.
 */
fun arcCenter(start: Point, mid: Point, end: Point): Point {
    val center = exactArcCenter(start, mid, end)
    return Point(center.x.coerceIn(CENTER_MIN, CENTER_MAX).rounded(), center.y.coerceIn(CENTER_MIN, CENTER_MAX).rounded())
}

/** The centre of the circle through three points, with the stand-ins of the whole-number form. */
fun arcCenter(start: RealPoint, mid: RealPoint, end: RealPoint): RealPoint {
    degenerateArcCenter(start, mid, end)?.let { return it }
    val b = mid - start
    val c = end - start
    val bSquared = fusedMultiplyAdd(b.x, b.x, b.y * b.y)
    val cSquared = fusedMultiplyAdd(c.x, c.x, c.y * c.y)
    val d = 2.0 * determinant(b.x, b.y, c.x, c.y)
    if (d == 0.0) return farArcCenter(start, end)
    val offset = RealPoint(determinant(bSquared, cSquared, b.y, c.y) / d, determinant(cSquared, bSquared, c.x, b.x) / d)
    return snappedArcCenter(start + offset, start, mid, end)
}

/** The centre of the arc from [start] to [end] that sweeps [angle]; the middle of the chord where the sweep is zero. */
fun arcCenter(start: RealPoint, end: RealPoint, angle: Angle): RealPoint {
    var from = start
    var to = end
    var sweep = angle
    if (sweep < Angle.ZERO) {
        from = to.also { to = from }
        sweep = -sweep
    }
    if (sweep > Angle.HALF) {
        from = to.also { to = from }
        sweep = Angle.FULL - sweep
    }
    val chord = (from - to).length
    val sine = (sweep / 2.0).sin()
    if (sine == 0.0) return (from + to) / 2.0
    val distance = (chord / 2.0 * (sweep / 2.0).cos() / sine).takeIf { it.isFinite() } ?: 0.0
    return from + (to - from).resized(chord / 2) + (to - from).resized(distance).rotated(-Angle.QUARTER)
}

/** Whether an arc through three points is straight: they are in line, or their circle is past the range of a coordinate. */
fun isStraightArc(start: Point, mid: Point, end: Point): Boolean {
    if (start == end) return false
    if (orientation(start, mid, end) == 0) return true
    val center = exactArcCenter(start, mid, end)
    return !(center.x in CENTER_MIN..CENTER_MAX && center.y in CENTER_MIN..CENTER_MAX)
}

/** The point halfway along the arc about [center], on the short way round, or the long way where [short] is false. */
fun arcMiddle(start: Point, end: Point, center: Point, short: Boolean = true): Point {
    val turn = (Angle.of(start - center) - Angle.of(end - center)).normalized180() / 2.0
    return start.rotated(center, if (short) turn else turn + Angle.HALF)
}

private fun exactArcCenter(start: Point, mid: Point, end: Point): RealPoint {
    val from = start.toReal()
    val to = end.toReal()
    degenerateArcCenter(from, mid.toReal(), to)?.let { return it }
    val bx = mid.x.toLong() - start.x
    val by = mid.y.toLong() - start.y
    val cx = end.x.toLong() - start.x
    val cy = end.y.toLong() - start.y
    val bSquared = Int128.ofProduct(bx, bx) + Int128.ofProduct(by, by)
    val cSquared = Int128.ofProduct(cx, cx) + Int128.ofProduct(cy, cy)
    val d = wideCross(bx, by, cx, cy) * 2
    if (d.sign == 0) return farArcCenter(from, to)
    // The start is part of the numerator, so that the sum rounds once.
    val divisor = d.toDouble()
    val x = (d * start.x.toLong() + bSquared * cy - cSquared * by).toDouble() / divisor
    val y = (d * start.y.toLong() + cSquared * bx - bSquared * cx).toDouble() / divisor
    return snappedArcCenter(RealPoint(x, y), from, mid.toReal(), to)
}

/** The stand-in where two of the points meet, or all three are within the noise of rounding. */
private fun degenerateArcCenter(start: RealPoint, mid: RealPoint, end: RealPoint): RealPoint? {
    val width = maxOf(start.x, mid.x, end.x) - minOf(start.x, mid.x, end.x)
    val height = maxOf(start.y, mid.y, end.y) - minOf(start.y, mid.y, end.y)
    val middle = RealPoint((start.x + mid.x + end.x) / 3.0, (start.y + mid.y + end.y) / 3.0)
    fun meet(a: RealPoint, b: RealPoint) = (a - b).squaredLength < MEETING_DISTANCE * MEETING_DISTANCE
    return when {
        width < CLUSTER_SIZE && height < CLUSTER_SIZE -> middle
        meet(start, mid) || meet(mid, end) -> (start + end) / 2.0
        meet(start, end) -> (start + mid) / 2.0
        else -> null
    }
}

private fun farArcCenter(start: RealPoint, end: RealPoint): RealPoint {
    val chord = end - start
    return (start + end) / 2.0 + RealPoint(chord.y, -chord.x).resized(FAR_RADIUS)
}

/** a·d − b·c, right to about the last bit however much of it cancels. */
private fun determinant(a: Double, b: Double, c: Double, d: Double): Double {
    val product = b * c
    val rest = fusedMultiplyAdd(-b, c, product)
    return fusedMultiplyAdd(a, d, -product) + rest
}

/** The nearest centre on a grid of 100 or 10 units, where the circle still passes within a unit of all three points. */
private fun snappedArcCenter(center: RealPoint, start: RealPoint, mid: RealPoint, end: RealPoint): RealPoint {
    if (!(abs(center.x) < LARGEST_EXACT) || !(abs(center.y) < LARGEST_EXACT)) return center
    fun fits(candidate: RealPoint): Boolean {
        val a = (candidate - start).length
        val b = (candidate - mid).length
        val c = (candidate - end).length
        return maxOf(a, b, c) - minOf(a, b, c) <= SNAP_TOLERANCE
    }
    fun snapped(grid: Double) = RealPoint(floor(center.x / grid + HALF_STEP) * grid, floor(center.y / grid + HALF_STEP) * grid)
    val coarse = snapped(COARSE_GRID)
    if (fits(coarse)) return coarse
    val fine = snapped(FINE_GRID)
    return if (fits(fine)) fine else center
}

/** Three points in a box this small are the noise of rounding. */
private const val CLUSTER_SIZE = 5.0

/** Two points closer than this are one point, rounded. */
private const val MEETING_DISTANCE = 2.0

private const val SNAP_TOLERANCE = 1.0
private const val COARSE_GRID = 100.0
private const val FINE_GRID = 10.0
private const val HALF_STEP = 0.5

/** The radius that stands in for a straight line's. */
private const val FAR_RADIUS = 1e17

/** Up to this size every whole number is a double. */
private const val LARGEST_EXACT = 9007199254740992.0

private const val CENTER_MIN = Int.MIN_VALUE + 100.0
private const val CENTER_MAX = Int.MAX_VALUE - 100.0
