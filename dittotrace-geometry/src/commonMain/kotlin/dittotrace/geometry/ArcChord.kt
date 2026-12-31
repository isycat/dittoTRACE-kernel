package dittotrace.geometry

import dittotrace.maths.asin
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * An arc described from its chord, which stays exact where the arc is almost straight and its centre far away. [along] is
 * the direction of the chord and [toCenter] the one from its middle to the centre, both of length 1.
 */
class ArcChord private constructor(start: Point, end: Point, val length: Double, val height: Double, isTurned: Boolean) {
    val halfLength: Double = length / 2.0
    val radius: Double = (halfLength * halfLength + height * height) / (2.0 * height)
    val along: RealPoint = RealPoint((end.x.toDouble() - start.x) / length, (end.y.toDouble() - start.y) / length)
    val toCenter: RealPoint = if (isTurned) -along.perpendicular else along.perpendicular
    val middle: RealPoint = RealPoint((start.x.toDouble() + end.x) * HALF, (start.y.toDouble() + end.y) * HALF)

    /** How far the centre is from the middle of the chord: below zero for more than half a turn. */
    val centerDistance: Double = radius - height
    val center: RealPoint get() = middle + toCenter * centerDistance

    val startAngle: Angle get() = Angle.of(-(along * (halfLength / radius)) - toCenter * (centerDistance / radius))
    val endAngle: Angle get() = Angle.of(along * (halfLength / radius) - toCenter * (centerDistance / radius))

    /** The size of the sweep. */
    val sweep: Angle get() = Angle.ofRadians(sweepRadians)
    val sweepRadians: Double get() {
        val turn = 2.0 * asin((halfLength / radius).coerceIn(0.0, 1.0))
        return if (height > radius) 2.0 * PI - turn else turn
    }

    companion object {
        /** Null where the points are in line or the ends meet. */
        fun of(start: Point, mid: Point, end: Point): ArcChord? {
            val dx = end.x.toDouble() - start.x
            val dy = end.y.toDouble() - start.y
            val length = sqrt(dx * dx + dy * dy)
            val cross = (mid.x.toDouble() - start.x) * dy - (mid.y.toDouble() - start.y) * dx
            if (length <= 0.0 || cross == 0.0) return null
            return ArcChord(start, end, length, abs(cross) / length, isTurned = cross < 0.0)
        }

        private const val HALF = 0.5
    }
}
