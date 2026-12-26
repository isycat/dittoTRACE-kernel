package dittotrace.gerber

import dittotrace.geometry.Angle
import dittotrace.geometry.ChamferedCorners
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet

/** A shape that is put down in one piece, as pads are. */
sealed interface FlashedShape {
    data class Circle(val diameter: Int) : FlashedShape

    data class Oval(val size: Point, val angle: Angle = Angle.ZERO) : FlashedShape

    data class Rectangle(val size: Point, val angle: Angle = Angle.ZERO) : FlashedShape

    data class RoundedRectangle(val size: Point, val radius: Int, val angle: Angle = Angle.ZERO) : FlashedShape

    /** A rectangle with some corners cut off by [ratio] of its shorter side, and the others rounded by [radius]. */
    data class ChamferedRectangle(
        val size: Point,
        val radius: Int,
        val ratio: Double,
        val chamfered: ChamferedCorners,
        val angle: Angle = Angle.ZERO,
    ) : FlashedShape

    /** Four [corners] about the middle, before they are turned by [angle]. */
    data class Trapezoid(val corners: List<Point>, val angle: Angle = Angle.ZERO) : FlashedShape

    /** Any [polygons], where they are on the board. Those that are the same but for their turn by [angle] share an aperture. */
    class Area(val polygons: PolygonSet, val angle: Angle = Angle.ZERO) : FlashedShape

    /** Three to twelve corners on a circle. */
    data class RegularPolygon(val diameter: Int, val corners: Int, val angle: Angle = Angle.ZERO) : FlashedShape
}
