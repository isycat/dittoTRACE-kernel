package dittotrace.geometry

import dittotrace.maths.rounded

/** This offset turned by [angle], which turns x towards minus y: anticlockwise where y points down. */
fun Point.rotated(angle: Angle): Point = when (val degrees = angle.normalized().degrees) {
    0.0 -> this
    QUARTER -> Point(y, -x)
    HALF -> Point(-x, -y)
    THREE_QUARTERS -> Point(-y, x)
    else -> {
        val sine = Angle(degrees).sin()
        val cosine = Angle(degrees).cos()
        Point((y * sine + x * cosine).rounded(), (y * cosine - x * sine).rounded())
    }
}

fun Point.rotated(center: Point, angle: Angle): Point = (this - center).rotated(angle) + center

/** This offset turned by [angle], which turns x towards minus y. */
fun RealPoint.rotated(angle: Angle): RealPoint = when (val degrees = angle.normalized().degrees) {
    0.0 -> this
    QUARTER -> RealPoint(y, -x)
    HALF -> RealPoint(-x, -y)
    THREE_QUARTERS -> RealPoint(-y, x)
    else -> {
        val sine = Angle(degrees).sin()
        val cosine = Angle(degrees).cos()
        RealPoint(y * sine + x * cosine, y * cosine - x * sine)
    }
}

fun RealPoint.rotated(center: RealPoint, angle: Angle): RealPoint = (this - center).rotated(angle) + center

private const val QUARTER = 90.0
private const val HALF = 180.0
private const val THREE_QUARTERS = 270.0
