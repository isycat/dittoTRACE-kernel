package dittotrace.drawing

import dittotrace.geometry.Disc
import dittotrace.geometry.Polyline
import dittotrace.geometry.Shape
import dittotrace.geometry.SimplePolygon
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.first
import dittotrace.geometry.isArcSegment
import dittotrace.geometry.last
import dittotrace.geometry.removeLast

/** The shapes a graphic covers, each side of a line on its own, with what it ends in. */
fun Graphic.shapes(error: Int, isFilled: Boolean = fill.kind != Fill.Kind.NONE): List<Shape> =
    areaShapes(error, isFilled) + edgeShapes(error, isFilled) + endingShapes()

/** The inside of the graphic, where it [isFilled]. An open curve has none. */
private fun Graphic.areaShapes(error: Int, isFilled: Boolean): List<Shape> = when {
    !isFilled -> emptyList()
    figure is Figure.Circle -> listOf(Disc(figure.center, figure.radius))
    figure.isClosed || figure is Figure.Polygon -> listOfNotNull(figure.area(error)?.let(::SimplePolygon))
    else -> emptyList()
}

private fun Graphic.edgeShapes(error: Int, isFilled: Boolean): List<Shape> =
    if (stroke.width <= 0 && isFilled && figure.isClosed) emptyList() else lines(error).flatMap { it.sides(stroke.width, error) }

/** The segments and arcs a line is made of, [width] wide. */
private fun Shape.sides(width: Int, error: Int): List<Shape> = when (this) {
    is Polyline -> arcs.map { it.withWidth(width) } +
        (0 until segmentCount).filterNot { isArcSegment(it) }.map { ThickSegment(segment(it), width) }
    is dittotrace.geometry.Ellipse -> toPolyline(error).sides(width, error)
    else -> listOf(this)
}

/** The shapes of what the graphic ends in. */
fun Graphic.endingShapes(): List<Shape> = endingOutlines().flatMap { (ending, outline) ->
    val width = if (ending.stroke.width > 0) {
        ending.stroke.width
    } else if (outline.isClosed) {
        0
    } else {
        maxOf(0, stroke.width)
    }
    val sides = (0 until outline.segmentCount).map { ThickSegment(outline.segment(it), width) }
    when {
        !outline.isClosed -> sides
        width > 0 -> listOf(SimplePolygon(outline)) + sides
        else -> listOf(SimplePolygon(outline))
    }
}

/** The outline of each ending in its place: open for an open arrow, closed for the others. */
internal fun Graphic.endingOutlines(): List<Pair<LineEnding, Polyline>> {
    if (startEnding.style == LineEnding.Style.NONE && endEnding.style == LineEnding.Style.NONE) return emptyList()
    val ends = figure.ends ?: return emptyList()
    val (atStart, atEnd) = figure.outwardAngles(startEnding, endEnding, stroke.width)
    return listOf(Triple(startEnding, ends.a, atStart), Triple(endEnding, ends.b, atEnd))
        .filter { it.first.style != LineEnding.Style.NONE }
        .map { (ending, at, angle) ->
            val points = ending.outline(at, angle, stroke.width)
            val isClosed = points.first() == points.last()
            if (isClosed) points.removeLast()
            ending to Polyline(points, isClosed)
        }
}
