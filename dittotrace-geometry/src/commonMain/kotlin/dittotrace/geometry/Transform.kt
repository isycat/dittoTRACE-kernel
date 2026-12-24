package dittotrace.geometry

import kotlin.math.abs

/** Where a footprint is: its points are scaled, then turned, then moved. */
data class Transform(
    val offset: Point = Point.ZERO,
    val rotation: Angle = Angle.ZERO,
    val scaleX: Double = 1.0,
    val scaleY: Double = 1.0,
) {
    val hasOneScale: Boolean get() = isSameScale(scaleX, scaleY)
    val hasUnitScale: Boolean get() = isSameScale(scaleX, 1.0) && isSameScale(scaleY, 1.0)
    val isIdentity: Boolean get() = offset == Point.ZERO && rotation.isZero && hasUnitScale

    /** What lengths are multiplied by, for things that keep their shape. */
    val lengthScale: Double get() = if (hasOneScale) scaleX else (scaleX + scaleY) / 2

    fun apply(p: Point): Point = apply(p.toReal()).rounded()

    fun apply(p: RealPoint): RealPoint = RealPoint(p.x * scaleX, p.y * scaleY).rotated(rotation) + offset.toReal()

    fun undo(p: Point): Point = undo(p.toReal()).rounded()

    fun undo(p: RealPoint): RealPoint = (p - offset.toReal()).rotated(-rotation).let { RealPoint(it.x / scaleX, it.y / scaleY) }

    /** This transform scaled further along the axes of the footprint, so that [fixed] stays where it is. */
    fun rescaledAround(fixed: Point, factorX: Double, factorY: Double): Transform {
        val own = (offset.toReal() - fixed.toReal()).rotated(-rotation)
        val moved = RealPoint(own.x * factorX, own.y * factorY).rotated(rotation)
        return Transform((fixed.toReal() + moved).rounded(), rotation, scaleX * factorX, scaleY * factorY)
    }

    /** Turning there and back can change a scale by its last bit. */
    private fun isSameScale(a: Double, b: Double) = abs(a - b) <= SCALE_TOLERANCE * maxOf(abs(a), abs(b))

    private companion object {
        const val SCALE_TOLERANCE = 1e-9
    }
}
