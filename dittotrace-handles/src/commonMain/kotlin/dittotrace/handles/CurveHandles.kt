package dittotrace.handles

import dittotrace.drawing.Figure
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.RealPoint
import dittotrace.geometry.normalized180
import dittotrace.geometry.rotated
import dittotrace.geometry.rounded
import dittotrace.geometry.toReal
import dittotrace.maths.atan2
import dittotrace.maths.cos
import dittotrace.maths.rounded
import dittotrace.maths.sin
import kotlin.math.abs

internal class SegmentHandles<T>(figure: Figure.Segment, made: (Figure) -> T) : PointHandles<Figure.Segment, T>(figure, made) {
    override fun Figure.Segment.points() = listOf(start to true, end to true)

    override fun Figure.Segment.with(index: Int, to: Point) = if (index == 0) copy(start = to) else copy(end = to)
}

/** The middle and the point that sets the radius. */
internal class CircleHandles<T>(figure: Figure.Circle, made: (Figure) -> T) : PointHandles<Figure.Circle, T>(figure, made) {
    override fun Figure.Circle.points() = listOf(center to false, edge to false)

    override fun Figure.Circle.with(index: Int, to: Point) = if (index == 0) Figure.Circle(to, edge + (to - center)) else copy(edge = to)
}

internal class BezierHandles<T>(figure: Figure.Bezier, made: (Figure) -> T) : PointHandles<Figure.Bezier, T>(figure, made) {
    override fun Figure.Bezier.points() = listOf(start to false, startControl to false, endControl to false, end to false)

    override fun Figure.Bezier.with(index: Int, to: Point) = when (index) {
        0 -> copy(start = to)
        1 -> copy(startControl = to)
        2 -> copy(endControl = to)
        else -> copy(end = to)
    }
}

/** The middle, the ends of the two radii, and of an arc its own ends. */
internal class EllipseHandles<T>(figure: Figure.Ellipse, made: (Figure) -> T) : PointHandles<Figure.Ellipse, T>(figure, made) {
    override fun Figure.Ellipse.points() = listOfNotNull(
        center to false,
        pointAt(Angle.ZERO) to true,
        pointAt(Angle.QUARTER) to true,
        startAngle?.let { pointAt(it) to true },
        endAngle?.let { pointAt(it) to true },
    )

    override fun Figure.Ellipse.with(index: Int, to: Point): Figure.Ellipse {
        val arm = to - center
        return when (index) {
            0 -> copy(center = to)
            1 -> copy(majorRadius = maxOf(1, arm.length), rotation = Angle.of(arm))
            2 -> copy(minorRadius = maxOf(1, abs(arm.toReal().rotated(rotation).y).rounded()))
            START -> near(startAngle, to).let {
                copy(
                    startAngle = it,
                    endAngle = it + (checkNotNull(endAngle) - checkNotNull(startAngle)),
                )
            }
            else -> copy(endAngle = near(endAngle, to))
        }
    }

    /** The angle at which the ellipse is nearest to the direction of [p], less than half a turn from [before]. */
    private fun Figure.Ellipse.near(before: Angle?, p: Point): Angle {
        val old = checkNotNull(before)
        return old + (angleAt(p) - old).normalized180()
    }

    private fun Figure.Ellipse.pointAt(angle: Angle): Point =
        (center.toReal() + RealPoint(majorRadius * cos(angle.radians), minorRadius * sin(angle.radians)).rotated(-rotation)).rounded()

    private fun Figure.Ellipse.angleAt(p: Point): Angle =
        (p - center).toReal().rotated(rotation).let { Angle.ofRadians(atan2(it.y / minorRadius, it.x / majorRadius)) }

    private companion object {
        const val START = 3
    }
}
