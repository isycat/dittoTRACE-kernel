package dittotrace.files

import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.Graphic
import dittotrace.drawing.LineEnding
import dittotrace.drawing.Stroke
import dittotrace.drawing.endingOutlines
import dittotrace.drawing.lines
import dittotrace.drawing.toPolyline
import dittotrace.geometry.Arc
import dittotrace.geometry.Ellipse
import dittotrace.geometry.Polyline
import dittotrace.geometry.Shape
import dittotrace.geometry.ThickSegment
import dittotrace.model.Uuid

/**
 * Draws graphics without what is new in KiCad 11: ellipses and what lines end in. Curves are off by [error] at most. Where the file
 * [hasOpenLines] a line of many sides is one figure, else each side is one. [noLine] is a stroke that is not drawn.
 */
class OlderGraphics(private val error: Int, private val hasOpenLines: Boolean, private val noLine: Stroke) {
    /** What is drawn in place of [graphic]: itself where nothing in it is new. */
    fun of(graphic: Graphic): List<Graphic> {
        val endings = graphic.endingOutlines()
        if (endings.isEmpty()) return figures(graphic.figure).map { Graphic(it, graphic.stroke, graphic.fill) }
        val body = graphic.lines(error).flatMap(::figures).map { Graphic(it, graphic.stroke, graphic.fill) }
        return body + endings.flatMap { (ending, outline) -> ending(ending, outline, graphic.stroke) }
    }

    private fun ending(ending: LineEnding, outline: Polyline, line: Stroke): List<Graphic> {
        val stroke = if (ending.stroke.color.isUnspecified) ending.stroke.copy(color = line.color) else ending.stroke
        if (!outline.isClosed) {
            val own = if (stroke.width > 0) stroke else line.copy(color = stroke.color)
            return open(outline).map { Graphic(it, own) }
        }
        val fill = if (stroke.color.isUnspecified) Fill(Fill.Kind.OUTLINE) else Fill(Fill.Kind.COLOR, stroke.color)
        return listOf(Graphic(Figure.Polygon(outline), if (stroke.width > 0) stroke else noLine, fill))
    }

    private fun figures(line: Shape): List<Figure> = when (line) {
        is ThickSegment -> listOf(Figure.Segment(line.segment.a, line.segment.b))
        is Arc -> listOf(Figure.Arc(line.start, line.mid, line.end, line.center))
        is Ellipse -> open(line.toPolyline(error))
        is Polyline -> open(line)
        else -> emptyList()
    }

    private fun figures(figure: Figure): List<Figure> {
        if (figure !is Figure.Ellipse) return listOf(figure)
        val line = figure.toPolyline(error)
        return if (line.isClosed) listOf(Figure.Polygon(line)) else open(line)
    }

    private fun open(line: Polyline): List<Figure> =
        if (hasOpenLines) listOf(Figure.Polygon(line)) else (1..<line.size).map { Figure.Segment(line[it - 1], line[it]) }
}

/** Which items there are in place of one, where that is not itself. */
class Pieces {
    private val byItem = HashMap<Uuid, List<Uuid>>()

    fun put(item: Uuid, others: List<Uuid>) {
        byItem[item] = others
    }

    /** The items that there are in place of [items]. */
    fun of(items: Collection<Uuid>): List<Uuid> = items.flatMap { item ->
        val others = byItem[item] ?: return@flatMap listOf(item)
        if (item in others) others else of(others)
    }
}
