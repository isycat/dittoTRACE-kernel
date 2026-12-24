package dittotrace.board.view

import dittotrace.board.AlignmentTarget
import dittotrace.board.BoardPicture
import dittotrace.board.ReferencePoint
import dittotrace.drawing.PictureDensity
import dittotrace.drawing.pictureSize
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Circle
import dittotrace.geometry.CompoundShape
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Rectangle
import dittotrace.geometry.Segment
import dittotrace.geometry.Shape
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.addOval
import dittotrace.geometry.addRing
import dittotrace.geometry.rotated
import dittotrace.maths.rounded

/** A circle and the two lines of a cross. */
class CrossForm(val lines: List<Segment>, val circle: Circle, private val width: Int, override val box: Box) : Form {
    override val shape: Shape by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val ring = PolygonSet().also { it.addRing(circle.center, circle.radius, width, FINE_ERROR, ErrorSide.INSIDE) }
        CompoundShape(lines.map { ThickSegment(it, width) } + ring)
    }

    override fun addTo(target: PolygonSet, clearance: Int, error: Int, side: ErrorSide) {
        lines.forEach { target.addOval(it.a, it.b, width + 2 * clearance, error, side) }
        target.addRing(circle.center, circle.radius, width + 2 * clearance, error, side)
    }
}

internal fun formOf(target: AlignmentTarget): CrossForm {
    val reach = (if (target.isSlanted) target.size / 1.5 else target.size / 2.0).rounded()
    val radius = (if (target.isSlanted) target.size / 2.0 else target.size / 3.0).rounded()
    val turn = if (target.isSlanted) Angle.EIGHTH else Angle.ZERO
    val lines = listOf(Point(reach, 0), Point(0, reach)).map { it.rotated(turn) }.map { Segment(target.at - it, target.at + it) }
    return CrossForm(lines, Circle(target.at, radius), target.width, boxAbout(target.at, target.size / 2))
}

internal fun formOf(point: ReferencePoint): CrossForm {
    val reach = point.size / 2
    val lines = listOf(Point(reach, reach), Point(reach, -reach)).map { Segment(point.at - it, point.at + it) }
    return CrossForm(lines, Circle(point.at, reach / 2), 0, boxAbout(point.at, reach))
}

private fun boxAbout(p: Point, reach: Int) = Box(p.x - reach, p.y - reach, p.x + reach, p.y + reach)

/** A picture as the rectangle it is in. */
class PictureForm(val source: BoardPicture) : Form {
    /** The size of the picture before it is turned. */
    val size: Point = pictureSize(source.image.array)?.let { pixels ->
        val scale = source.scale * UNITS_PER_INCH / PictureDensity.of(source.image.array).perInch
        Point((pixels.x * scale).rounded(), (pixels.y * scale).rounded())
    } ?: Point.ZERO

    override val box: Box = Box.ofCenter(source.at, size.x.toLong(), size.y.toLong()).rotated(source.at, source.rotation)

    override val shape: Shape get() = Rectangle(box.origin, Point(box.width.toInt(), box.height.toInt()))

    override fun addTo(target: PolygonSet, clearance: Int, error: Int, side: ErrorSide) = target.add(PolygonSet(box.inflated(clearance)))

    private companion object {
        const val UNITS_PER_INCH = 25_400_000.0
    }
}
