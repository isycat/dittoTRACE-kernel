package dittotrace.geometry

import dittotrace.maths.acos
import dittotrace.maths.asin
import dittotrace.maths.atan
import dittotrace.maths.atan2
import dittotrace.maths.cos
import dittotrace.maths.nearlyEqual
import dittotrace.maths.rounded
import dittotrace.maths.sin
import dittotrace.maths.tan
import kotlin.jvm.JvmInline
import kotlin.math.abs
import kotlin.math.withSign

/** An angle in degrees. It may be past a full turn: [normalized] and its kin bring it into a range. */
@JvmInline
value class Angle(val degrees: Double) : Comparable<Angle> {
    val radians: Double get() = degrees * RADIANS_PER_DEGREE
    val tenths: Int get() = (degrees * TENTHS).rounded()

    operator fun plus(other: Angle): Angle = Angle(degrees + other.degrees)
    operator fun minus(other: Angle): Angle = Angle(degrees - other.degrees)
    operator fun unaryMinus(): Angle = Angle(-degrees)
    operator fun times(factor: Double): Angle = Angle(degrees * factor)
    operator fun div(divisor: Double): Angle = Angle(degrees / divisor)
    operator fun div(divisor: Angle): Double = degrees / divisor.degrees

    override fun compareTo(other: Angle): Int = if (degrees < other.degrees) {
        -1
    } else if (degrees > other.degrees) {
        1
    } else {
        0
    }

    val isZero: Boolean get() = degrees == 0.0
    val isHorizontal: Boolean get() = degrees == 0.0 || degrees == HALF_TURN
    val isVertical: Boolean get() = degrees == QUARTER_TURN || degrees == THREE_QUARTERS

    /** Whether this is a whole number of quarter turns, or less than rounding short of one. */
    val isCardinal: Boolean get() {
        val rest = degrees.rem(QUARTER_TURN)
        return degrees.isFinite() && (rest == 0.0 || (rest < 0.0 && rest + QUARTER_TURN == QUARTER_TURN))
    }

    /** Whether this points straight up or down, turns left out. */
    val isCardinalVertical: Boolean get() = degrees.isFinite() && abs(degrees).rem(HALF_TURN) == QUARTER_TURN

    override fun toString(): String = "$degrees°"

    companion object {
        val ZERO: Angle = Angle(0.0)
        val EIGHTH: Angle = Angle(EIGHTH_TURN)
        val QUARTER: Angle = Angle(QUARTER_TURN)
        val HALF: Angle = Angle(HALF_TURN)
        val THREE_QUARTER: Angle = Angle(THREE_QUARTERS)
        val FULL: Angle = Angle(FULL_TURN)

        fun ofRadians(value: Double): Angle = Angle(value / RADIANS_PER_DEGREE)
        fun ofTenths(value: Double): Angle = Angle(value / TENTHS)

        fun arccos(x: Double): Angle = ofRadians(acos(x))
        fun arcsin(x: Double): Angle = ofRadians(asin(x))
        fun arctan(x: Double): Angle = ofRadians(atan(x))
        fun arctan2(y: Double, x: Double): Angle = ofRadians(atan2(y, x))

        /** The direction of an offset, exact at the multiples of 45°. */
        fun of(x: Double, y: Double): Angle = Angle(
            when {
                y == 0.0 -> if (x >= 0.0) 0.0 else -HALF_TURN
                x == 0.0 -> if (y >= 0.0) QUARTER_TURN else -QUARTER_TURN
                x == y -> if (x >= 0.0) EIGHTH_TURN else EIGHTH_TURN - HALF_TURN
                x == -y -> if (x >= 0.0) -EIGHTH_TURN else HALF_TURN - EIGHTH_TURN
                else -> atan2(y, x) / RADIANS_PER_DEGREE
            },
        )

        fun of(offset: Point): Angle = of(offset.x.toDouble(), offset.y.toDouble())
        fun of(offset: RealPoint): Angle = of(offset.x, offset.y)

        /** The direction from one point to another, right for points further apart than an [Int] holds. */
        fun between(from: Point, to: Point): Angle = of(to.x.toDouble() - from.x, to.y.toDouble() - from.y)
    }
}

/** The sine, exact at the multiples of 45°. */
fun Angle.sin(): Double {
    val turned = normalized().degrees
    return when (turned) {
        0.0, HALF_TURN -> 0.0
        EIGHTH_TURN, HALF_TURN - EIGHTH_TURN -> HALF_ROOT
        HALF_TURN + EIGHTH_TURN, FULL_TURN - EIGHTH_TURN -> -HALF_ROOT
        QUARTER_TURN -> 1.0
        THREE_QUARTERS -> -1.0
        else -> sin(radians)
    }
}

/** The cosine, exact at the multiples of 45°. */
fun Angle.cos(): Double {
    val turned = normalized().degrees
    return when (turned) {
        0.0 -> 1.0
        HALF_TURN -> -1.0
        QUARTER_TURN, THREE_QUARTERS -> 0.0
        EIGHTH_TURN, FULL_TURN - EIGHTH_TURN -> HALF_ROOT
        HALF_TURN - EIGHTH_TURN, HALF_TURN + EIGHTH_TURN -> -HALF_ROOT
        else -> cos(radians)
    }
}

fun Angle.tan(): Double = tan(radians)

fun Angle.isParallelTo(other: Angle): Boolean {
    fun direction(angle: Angle): Double {
        val folded = angle.normalized90().degrees
        return if (nearlyEqual(folded, -QUARTER_TURN)) QUARTER_TURN else folded
    }
    return nearlyEqual(direction(this), direction(other))
}

/** This angle mirrored about an axis at [axis]. */
fun Angle.reflected(axis: Angle): Angle = Angle(2.0 * axis.degrees - degrees)

fun abs(angle: Angle): Angle = Angle(abs(angle.degrees))

fun minOf(a: Angle, b: Angle): Angle = if (b < a) b else a

fun maxOf(a: Angle, b: Angle): Angle = if (b > a) b else a

/** Which way an item is turned: an angle in [0°, 360°). */
@JvmInline
value class Orientation private constructor(val angle: Angle) {
    operator fun plus(turn: Angle): Orientation = of(angle + turn)
    operator fun minus(turn: Angle): Orientation = of(angle - turn)
    operator fun unaryMinus(): Orientation = of(-angle)
    operator fun minus(other: Orientation): Angle = angle - other.angle

    fun reflected(axis: Angle): Orientation = of(angle.reflected(axis))

    override fun toString(): String = angle.toString()

    companion object {
        val ZERO: Orientation = Orientation(Angle.ZERO)

        // Adding zero turns -0 into 0.
        fun of(angle: Angle): Orientation = Orientation(Angle(angle.normalized().degrees + 0.0))
    }
}

/** [value] within two periods of zero, so that a huge angle takes no more steps to bring into range than a small one. */
internal fun folded(value: Double, period: Double): Double = when {
    !value.isFinite() -> 0.0
    abs(value) < 2.0 * period -> value
    else -> value.rem(period) + period.withSign(value)
}

private const val RADIANS_PER_DEGREE = 3.141592653589793 / 180.0
internal const val EIGHTH_TURN = 45.0
internal const val QUARTER_TURN = 90.0
internal const val HALF_TURN = 180.0
private const val THREE_QUARTERS = 270.0
internal const val FULL_TURN = 360.0
internal const val TENTHS = 10.0
