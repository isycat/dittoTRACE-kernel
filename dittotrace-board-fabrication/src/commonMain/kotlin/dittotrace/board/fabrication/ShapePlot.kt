package dittotrace.board.fabrication

import dittotrace.drawing.DashLengths
import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.Graphic
import dittotrace.drawing.dashes
import dittotrace.drawing.endingOutlines
import dittotrace.drawing.isSolid
import dittotrace.drawing.lines
import dittotrace.geometry.Angle
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Rectangle
import dittotrace.geometry.Segment
import dittotrace.geometry.Shape
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.fracture
import dittotrace.geometry.inflate
import dittotrace.gerber.ArcPlace
import dittotrace.gerber.GerberWriter
import dittotrace.gerber.ItemAttributes
import kotlin.math.PI

/** Draws lines and areas into a Gerber file. Curves that it has to break up are off by [error] at most. */
internal class ShapePlot(private val writer: GerberWriter, private val dashes: DashLengths, private val error: Int) {
    /** How a graphic is drawn on one layer. */
    private class Ink(
        val graphic: Graphic,
        val width: Int,
        val isSolid: Boolean,
        /** What the inside grows by; below zero where an opening is smaller than what it is over. */
        val growth: Int,
        val item: ItemAttributes,
    ) {
        val figure: Figure get() = graphic.figure
    }

    /**
     * Draws [graphic], or where [opening] is given the opening in the solder mask over it, which goes further by that much.
     * Its [hatching] is drawn after it.
     */
    fun draw(graphic: Graphic, item: ItemAttributes, opening: Int? = null, hatching: PolygonSet? = null) {
        val kind = graphic.fill.kind
        val wanted = graphic.stroke.width + 2 * (opening ?: 0)
        val width = if (opening == null) graphic.stroke.width else maxOf(0, wanted)
        val isSolid = kind != Fill.Kind.NONE && (!kind.isHatched || opening != null)
        val ink = Ink(graphic.copy(stroke = graphic.stroke.copy(width = width)), width, isSolid, minOf(0, wanted), item)
        if (graphic.stroke.style.isSolid) drawSolid(ink) else writer.strokes(graphic.dashes(dashes, error), width, item)
        drawEndings(ink)
        if (opening == null) hatching?.let { fill(it, item) }
    }

    private fun drawSolid(ink: Ink) = when (val figure = ink.figure) {
        is Figure.Segment, is Figure.Bezier -> ink.graphic.lines(error).forEach { writer.strokes(it.sides(), ink.width, ink.item) }
        is Figure.Circle -> circle(ink, figure)
        is Figure.Arc -> arc(ink, figure)
        is Figure.Rectangle -> rectangle(ink, figure)
        is Figure.Polygon -> polygon(ink, figure)
        is Figure.Ellipse -> ellipse(ink, figure)
    }

    private fun Shape.sides(): List<Segment> = when (this) {
        is ThickSegment -> listOf(segment)
        is Polyline -> (0 until segmentCount).map(::segment)
        else -> emptyList()
    }

    private fun circle(ink: Ink, figure: Figure.Circle) {
        val diameter = figure.radius * 2
        if (ink.isSolid) {
            writer.disc(figure.center, maxOf(0, diameter + ink.width + ink.growth), ink.item)
        } else {
            writer.circle(figure.center, diameter, ink.width, ink.item)
        }
    }

    private fun arc(ink: Ink, figure: Figure.Arc) {
        val sweep = figure.sweep
        if (sweep.degrees == Angle.FULL.degrees) return writer.circle(figure.center, figure.radius * 2, ink.width, ink.item)
        val perUnit = Angle.HALF.degrees / (PI * figure.radius)
        val before = Angle(perUnit * ink.graphic.startEnding.shortening(ink.width))
        val after = Angle(perUnit * ink.graphic.endEnding.shortening(ink.width))
        val rest = sweep - before - after
        if (rest <= Angle.ZERO) return
        writer.arc(ArcPlace(figure.center, figure.radius.toDouble(), figure.startAngle + before, rest), ink.width, ink.item)
    }

    private fun rectangle(ink: Ink, figure: Figure.Rectangle) {
        val box = figure.box.inflated(ink.growth)
        outlineAndInside(ink, Rectangle(box).copy(cornerRadius = figure.cornerRadius + ink.growth).outline())
    }

    private fun ellipse(ink: Ink, figure: Figure.Ellipse) {
        val line = figure.curve().toPolyline(error)
        if (figure.isArc) return writer.outline(line, ink.width, ink.item)
        line.isClosed = true
        outlineAndInside(ink, line)
    }

    private fun outlineAndInside(ink: Ink, line: Polyline) {
        if (ink.width != 0 || !ink.isSolid) writer.outline(line, ink.width, ink.item)
        if (ink.isSolid) writer.region(line, ink.item)
    }

    private fun polygon(ink: Ink, figure: Figure.Polygon) {
        if (figure.line.size < CORNERS_OF_AREA) return
        if (ink.width > 0) ink.graphic.lines(error).forEach { writer.outline(it as Polyline, ink.width, ink.item) }
        if (!ink.isSolid) return
        val area = PolygonSet(figure.line.copy().also { it.isClosed = true })
        area.fracture()
        if (ink.growth < 0) area.inflate(ink.growth / 2, CornerStyle.ROUNDED, error)
        fill(area, ink.item)
    }

    private fun drawEndings(ink: Ink) {
        for ((ending, outline) in ink.graphic.endingOutlines()) {
            // Only regions that stand for the shape as a whole say what they are for.
            if (outline.isClosed) writer.region(outline, ink.item.copy(function = null))
            val width = if (ending.stroke.width > 0 || outline.isClosed) ending.stroke.width else ink.width
            if (width > 0) writer.outline(outline, width, ink.item)
        }
    }

    /** Fills [area], whose polygons have no holes. */
    fun fill(area: PolygonSet, item: ItemAttributes) {
        for (polygon in area.polygons) writer.region(polygon.outline, item)
    }

    private companion object {
        const val CORNERS_OF_AREA = 3
    }
}
