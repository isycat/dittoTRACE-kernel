package dittotrace.drawing

import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.geometry.PointList
import dittotrace.geometry.Polyline
import dittotrace.geometry.arcCenter
import dittotrace.geometry.corners
import dittotrace.geometry.first
import dittotrace.geometry.isStraightArc
import dittotrace.geometry.mirrored
import dittotrace.geometry.normalized
import dittotrace.geometry.normalized720
import dittotrace.geometry.reflect
import dittotrace.geometry.reflected
import dittotrace.geometry.rotated
import dittotrace.geometry.samePoints
import dittotrace.geometry.toReal
import dittotrace.maths.rounded
import kotlin.math.sqrt
import dittotrace.geometry.Ellipse as EllipseCurve
import dittotrace.geometry.Rectangle as RectangleShape
import dittotrace.geometry.Segment as Line

/** The geometry of a drawn shape. */
sealed interface Figure {
    data class Segment(val start: Point, val end: Point) : Figure

    /** A rectangle between two opposite corners, in the order they were drawn. */
    data class Rectangle(val start: Point, val end: Point, val cornerRadius: Int = 0) : Figure {
        val box: Box get() = Box.ofCorners(start, end)

        /** The outline from the top left corner to the right. Where the corners are rounded, it is off by [error] at most. */
        fun outline(error: Int): Polyline = if (cornerRadius > 0) {
            RectangleShape(box).copy(cornerRadius = cornerRadius).outline(error)
        } else {
            Polyline(PointList.of(box.corners()), closed = true)
        }
    }

    /** A circle around [center] through [edge]. */
    data class Circle(val center: Point, val edge: Point) : Figure {
        constructor(center: Point, radius: Int) : this(center, Point(center.x + radius, center.y))

        val radius: Int get() = roundedDistance(center, edge)
    }

    /** An arc whose angle grows from [start] through [mid] to [end]. */
    data class Arc(val start: Point, val mid: Point, val end: Point, val center: Point) : Figure {
        val radius: Int get() = roundedDistance(center, start)
        val startAngle: Angle get() = Angle.between(center, start)
        val sweep: Angle get() = (Angle.between(center, end) - startAngle).let { if (it.degrees <= 0.0) it + Angle.FULL else it }

        companion object {
            /** The arc about [center] from [start] to [end], the way the angle grows. */
            fun about(center: Point, start: Point, end: Point): Arc =
                Arc(start, start, end, center).let { it.copy(mid = start.rotated(center, -it.sweep / 2.0)) }

            /** The arc about [center] from [start] on by [angle]. Where that is below zero, [start] becomes its end. */
            fun turning(center: Point, start: Point, angle: Angle): Arc {
                val other = start.rotated(center, -angle.normalized720())
                return if (angle < Angle.ZERO) about(center, other, start) else about(center, start, other)
            }

            /**
             * The arc through three points. Its ends change places where the angle does not grow from the first to the last. As in
             * KiCad, [mid] has to be near the middle for that; where it is near neither middle, the arc gets one of its own, so that
             * its ends do not change places each time it is read.
             */
            fun through(start: Point, mid: Point, end: Point): Arc {
                val center = arcCenter(start, mid, end)
                val forward = about(center, start, end)
                if (forward.isNearMiddle(mid)) return forward.copy(mid = mid)
                val backward = about(center, end, start)
                return if (backward.isNearMiddle(mid)) backward.copy(mid = mid) else backward
            }

            private fun Arc.isNearMiddle(point: Point) = (mid - point).squaredLength <= (mid - center).squaredLength
        }
    }

    data class Bezier(val start: Point, val startControl: Point, val endControl: Point, val end: Point) : Figure

    /** An ellipse, or the part of one from [startAngle] to [endAngle] where both are given. */
    data class Ellipse(
        val center: Point,
        val majorRadius: Int,
        val minorRadius: Int,
        val rotation: Angle = Angle.ZERO,
        val startAngle: Angle? = null,
        val endAngle: Angle? = null,
    ) : Figure {
        val isArc: Boolean get() = startAngle != null

        /** The curve itself, its larger radius first. */
        fun curve(): EllipseCurve = if (startAngle != null && endAngle != null) {
            EllipseCurve.arc(center, majorRadius, minorRadius, rotation, startAngle to endAngle)
        } else {
            EllipseCurve.of(center, majorRadius, minorRadius, rotation)
        }
    }

    /** A polygon where [line] is closed, a line of segments where it is open. Nothing may change [line] once it is here. */
    class Polygon(val line: Polyline) : Figure {
        override fun equals(other: Any?): Boolean = other is Polygon && line.isClosed == other.line.isClosed &&
            line.samePoints(other.line) && line.arcs == other.line.arcs

        override fun hashCode(): Int = line.points.hashCode()

        override fun toString(): String = line.toString()
    }

    /** The point the figure is placed by. */
    val anchor: Point get() = when (this) {
        is Segment -> start
        is Rectangle -> start
        is Circle -> center
        is Arc -> center
        is Bezier -> start
        is Ellipse -> center
        is Polygon -> line.points.first()
    }

    fun moved(offset: Point): Figure = when (this) {
        is Segment -> Segment(start + offset, end + offset)
        is Rectangle -> copy(start = start + offset, end = end + offset)
        is Circle -> Circle(center + offset, edge + offset)
        is Arc -> Arc(start + offset, mid + offset, end + offset, center + offset)
        is Bezier -> Bezier(start + offset, startControl + offset, endControl + offset, end + offset)
        is Ellipse -> copy(center = center + offset)
        is Polygon -> Polygon(line.moved(offset))
    }

    /** This turned about [center]. A rectangle turned askew becomes a polygon, its rounded corners off by [error] at most. */
    fun rotated(center: Point, angle: Angle, error: Int): Figure = when (this) {
        is Segment -> Segment(start.rotated(center, angle), end.rotated(center, angle))
        is Rectangle -> if (angle.isCardinal) {
            copy(start = start.rotated(center, angle), end = end.rotated(center, angle))
        } else {
            Polygon(outline(error).rotated(angle, center))
        }
        is Circle -> Circle(this.center.rotated(center, angle), edge.rotated(center, angle))
        is Arc -> Arc(
            start.rotated(center, angle),
            mid.rotated(center, angle),
            end.rotated(center, angle),
            this.center.rotated(center, angle),
        )
        is Bezier -> Bezier(
            start.rotated(center, angle),
            startControl.rotated(center, angle),
            endControl.rotated(center, angle),
            end.rotated(center, angle),
        )
        is Ellipse -> copy(center = this.center.rotated(center, angle), rotation = rotation - angle)
        is Polygon -> Polygon(line.rotated(angle, center))
    }

    /** This turned over about [center]. An arc's ends change places. */
    fun mirrored(center: Point, flip: Flip): Figure = when (this) {
        is Segment -> Segment(start.mirrored(center, flip), end.mirrored(center, flip))
        is Rectangle -> copy(start = start.mirrored(center, flip), end = end.mirrored(center, flip))
        is Circle -> Circle(this.center.mirrored(center, flip), edge.mirrored(center, flip))
        is Arc -> Arc(
            end.mirrored(center, flip),
            mid.mirrored(center, flip),
            start.mirrored(center, flip),
            this.center.mirrored(center, flip),
        )
        is Bezier -> Bezier(
            start.mirrored(center, flip),
            startControl.mirrored(center, flip),
            endControl.mirrored(center, flip),
            end.mirrored(center, flip),
        )
        is Ellipse -> copy(
            center = this.center.mirrored(center, flip),
            rotation = -rotation,
            startAngle = endAngle?.let { if (flip == Flip.LEFT_RIGHT) Angle.HALF - it else -it },
            endAngle = startAngle?.let { if (flip == Flip.LEFT_RIGHT) Angle.HALF - it else -it },
        )
        is Polygon -> Polygon(line.mirrored(center, flip))
    }

    /** This mirrored in the line of [axis]. An arc's ends change places. A rectangle mirrored askew becomes a polygon, off by [error] at most. */
    fun mirrored(axis: Line, error: Int): Figure = when (this) {
        is Segment -> Segment(axis.reflect(start), axis.reflect(end))
        is Rectangle -> if (axis.a.x == axis.b.x || axis.a.y == axis.b.y) {
            copy(start = axis.reflect(start), end = axis.reflect(end))
        } else {
            Polygon(outline(error).mirrored(axis))
        }
        is Circle -> Circle(axis.reflect(center), axis.reflect(edge))
        is Arc -> Arc.through(axis.reflect(start), axis.reflect(mid), axis.reflect(end))
        is Bezier -> Bezier(axis.reflect(start), axis.reflect(startControl), axis.reflect(endControl), axis.reflect(end))
        is Ellipse -> copy(
            center = axis.reflect(center),
            rotation = rotation.reflected(Angle.of(axis.b - axis.a)).normalized(),
            startAngle = endAngle?.unaryMinus(),
            endAngle = startAngle?.unaryMinus(),
        )
        is Polygon -> Polygon(line.mirrored(axis))
    }

    companion object {
        /** The arc through three points, or the segment between the outer two where they are in line. */
        fun arcOrSegment(start: Point, mid: Point, end: Point): Figure =
            if (isStraightArc(start, mid, end)) Segment(start, end) else Arc.through(start, mid, end)

        private fun roundedDistance(a: Point, b: Point): Int =
            maxOf(1, minOf(sqrt((a - b).toReal().squaredLength), Int.MAX_VALUE / 2.0).rounded())
    }
}
