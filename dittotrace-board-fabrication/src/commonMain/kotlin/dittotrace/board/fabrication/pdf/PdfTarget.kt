package dittotrace.board.fabrication.pdf

import dittotrace.board.fabrication.TextTarget
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.ChamferedCorners
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PointList
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Rectangle
import dittotrace.geometry.Segment
import dittotrace.geometry.addRoundedRectangle
import dittotrace.geometry.cos
import dittotrace.geometry.rotated
import dittotrace.geometry.sin
import dittotrace.gerber.ArcPlace
import dittotrace.gerber.FlashedShape
import dittotrace.gerber.ItemAttributes
import dittotrace.gerber.PlotTarget
import dittotrace.gerber.segment
import dittotrace.maths.rounded
import dittotrace.pdf.PdfPath
import dittotrace.pdf.PdfPen

/** Draws the shapes that layers of a board are made of on a page. */
internal class PdfTarget(private val pen: PdfPen) :
    PlotTarget,
    TextTarget {
    private val page = pen.page

    /** Nothing can be taken away from a page, so what would be is not to be drawn on it. */
    override fun polarity(isDark: Boolean) = Unit

    override fun endGroup() = Unit

    override fun words(text: String, at: Point, format: TextFormat) = pen.writeWords(text, at, format)

    override fun flash(shape: FlashedShape, at: Point, item: ItemAttributes) = when (shape) {
        is FlashedShape.Circle -> disc(at, shape.diameter, item)
        is FlashedShape.Oval -> oval(shape, at)
        is FlashedShape.Rectangle -> rounded(FlashedShape.RoundedRectangle(shape.size, 0, shape.angle), at)
        is FlashedShape.RoundedRectangle -> rounded(shape, at)
        is FlashedShape.ChamferedRectangle -> chamfered(shape, at)
        is FlashedShape.Trapezoid -> corners(shape.corners.map { it.rotated(shape.angle) + at })
        is FlashedShape.Area -> page.fill(PdfPath().also { it.add(shape.polygons) })
        is FlashedShape.RegularPolygon -> corners(
            List(shape.corners) {
                val angle = Angle.FULL / shape.corners.toDouble() * it.toDouble() - shape.angle
                at + Point((shape.diameter / 2 * angle.cos()).rounded(), (shape.diameter / 2 * angle.sin()).rounded())
            },
        )
    }

    private fun corners(corners: List<Point>) = region(Polyline(PointList.of(corners), closed = true), ItemAttributes.NONE)

    private fun oval(shape: FlashedShape.Oval, at: Point) {
        val (x, y) = shape.size
        val half = (if (x > y) Point((x - y) / 2, 0) else Point(0, (y - x) / 2)).rotated(shape.angle)
        segment(Segment(at - half, at + half), minOf(x, y))
    }

    private fun rounded(shape: FlashedShape.RoundedRectangle, at: Point) {
        val half = shape.size / 2
        val radius = minOf(shape.radius, half.x, half.y)
        val outline = Rectangle(Box(-half.x, -half.y, shape.size.x - half.x, shape.size.y - half.y)).copy(cornerRadius = radius).outline()
        region(outline.rotated(shape.angle, Point.ZERO).moved(at), ItemAttributes.NONE)
    }

    private fun chamfered(shape: FlashedShape.ChamferedRectangle, at: Point) {
        val cut: ChamferedCorners = shape.chamfered
        val area = PolygonSet()
        area.addRoundedRectangle(at, shape.size, shape.radius, ERROR, ErrorSide.INSIDE, shape.angle, shape.ratio, cut)
        page.fill(PdfPath().also { it.add(area) })
    }

    override fun strokes(segments: List<Segment>, width: Int, item: ItemAttributes) = page.stroke(
        PdfPath().also {
            segments.forEach(it::add)
        },
        width,
    )

    override fun arc(place: ArcPlace, width: Int, item: ItemAttributes) =
        page.stroke(PdfPath().also { it.addArc(place.center, place.radius, place.start, place.sweep) }, width)

    override fun circle(center: Point, diameter: Int, width: Int, item: ItemAttributes) = page.strokeCircle(center, diameter / 2.0, width)

    override fun disc(center: Point, diameter: Int, item: ItemAttributes) = page.fill(
        PdfPath().also {
            it.addCircle(center, diameter / 2.0)
        },
    )

    override fun outline(line: Polyline, width: Int, item: ItemAttributes) = page.stroke(PdfPath().also { it.add(line) }, width)

    override fun region(line: Polyline, item: ItemAttributes) = page.fill(PdfPath().also { it.add(line) })

    private companion object {
        const val ERROR = 1_000
    }
}
