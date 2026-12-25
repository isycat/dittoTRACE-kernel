package dittotrace.geometry

import dittotrace.maths.Int128
import dittotrace.maths.clampedToInt
import dittotrace.maths.hypot
import dittotrace.maths.rounded
import dittotrace.maths.roundedHypotenuse
import kotlin.jvm.JvmInline
import kotlin.math.abs

/** A place or an offset in whole units: nanometres on a board, 100 nm in a schematic. Sums wrap as [Int] does. */
@JvmInline
value class Point(val packed: Long) : Comparable<Point> {
    constructor(x: Int, y: Int) : this((x.toLong() shl WORD_BITS) or (y.toLong() and WORD))

    val x: Int get() = (packed shr WORD_BITS).toInt()
    val y: Int get() = packed.toInt()

    operator fun component1(): Int = x
    operator fun component2(): Int = y

    operator fun plus(other: Point): Point = Point(x + other.x, y + other.y)
    operator fun minus(other: Point): Point = Point(x - other.x, y - other.y)
    operator fun unaryMinus(): Point = Point(-x, -y)
    operator fun times(factor: Int): Point = Point(x * factor, y * factor)

    /** Each coordinate over [divisor] to the nearest whole number, halves away from zero. */
    operator fun div(divisor: Double): Point = Point((x / divisor).rounded(), (y / divisor).rounded())
    operator fun div(divisor: Int): Point = this / divisor.toDouble()

    /** By x, then by y. */
    override fun compareTo(other: Point): Int = if (x != other.x) x.compareTo(other.x) else y.compareTo(other.y)

    fun cross(other: Point): Long = x.toLong() * other.y - y.toLong() * other.x
    fun dot(other: Point): Long = x.toLong() * other.x + y.toLong() * other.y

    /** The length to the nearest whole number, at most [Int.MAX_VALUE]. */
    val length: Int get() {
        val root = roundedHypotenuse(x.toLong(), y.toLong())
        return if (root > Int.MAX_VALUE) Int.MAX_VALUE else root.toInt()
    }

    /** The square of the length, at most [Long.MAX_VALUE]. */
    val squaredLength: Long get() {
        val sum = x.toLong() * x + y.toLong() * y
        return if (sum < 0) Long.MAX_VALUE else sum
    }

    /** This offset turned a quarter turn. */
    val perpendicular: Point get() = Point(-y, x)

    override fun toString(): String = "($x, $y)"

    companion object {
        val ZERO: Point = Point(0L)

        /** The point with these coordinates, each held to the range of [Int]. */
        fun clamped(x: Long, y: Long): Point = Point(x.clampedToInt(), y.clampedToInt())
    }
}

/** A place or an offset with fractions of a unit. */
data class RealPoint(val x: Double, val y: Double) {
    operator fun plus(other: RealPoint): RealPoint = RealPoint(x + other.x, y + other.y)
    operator fun minus(other: RealPoint): RealPoint = RealPoint(x - other.x, y - other.y)
    operator fun unaryMinus(): RealPoint = RealPoint(-x, -y)
    operator fun times(factor: Double): RealPoint = RealPoint(x * factor, y * factor)
    operator fun div(divisor: Double): RealPoint = RealPoint(x / divisor, y / divisor)

    fun cross(other: RealPoint): Double = x * other.y - y * other.x
    fun dot(other: RealPoint): Double = x * other.x + y * other.y

    val length: Double get() = when {
        abs(x) == abs(y) -> abs(x) * ROOT_2
        x == 0.0 -> abs(y)
        y == 0.0 -> abs(x)
        else -> hypot(x, y)
    }

    val squaredLength: Double get() = x * x + y * y

    val perpendicular: RealPoint get() = RealPoint(-y, x)

    companion object {
        val ZERO: RealPoint = RealPoint(0.0, 0.0)
    }
}

/** The cross product of two offsets of up to 64 bits, exactly. */
fun wideCross(ax: Long, ay: Long, bx: Long, by: Long): Int128 = Int128.ofProduct(ax, by) - Int128.ofProduct(ay, bx)

/** The first of two points by x, then by y. */
fun minOf(a: Point, b: Point): Point = if (b < a) b else a

/** The last of two points by x, then by y. */
fun maxOf(a: Point, b: Point): Point = if (b > a) b else a

internal const val WORD_BITS = 32
internal const val WORD = 0xFFFFFFFFL
internal const val ROOT_2 = 1.4142135623730951
internal const val HALF_ROOT = 0.7071067811865476
