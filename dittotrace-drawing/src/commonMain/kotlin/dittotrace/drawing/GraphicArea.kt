package dittotrace.drawing

import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Box
import dittotrace.geometry.CompoundShape
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.Ellipse
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PointList
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.Shape
import dittotrace.geometry.SimplePolygon
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.addArc
import dittotrace.geometry.addCircle
import dittotrace.geometry.addOval
import dittotrace.geometry.addRing
import dittotrace.geometry.addRoundedRectangle
import dittotrace.geometry.corners
import dittotrace.geometry.forgetArcs
import dittotrace.geometry.fracture
import dittotrace.geometry.hatchLines
import dittotrace.geometry.hitsSegment
import dittotrace.geometry.inflate
import dittotrace.geometry.intersectsCircleEdge
import dittotrace.geometry.isArcSegment
import dittotrace.geometry.normalized
import dittotrace.geometry.outline
import dittotrace.geometry.picks
import dittotrace.geometry.subtract
import dittotrace.geometry.toReal
import kotlin.math.abs

/** The box of all a graphic covers, with its line and what it ends in. */
val Graphic.box: Box get() = endingShapes().fold(figure.box(fill.kind != Fill.Kind.NONE).inflated(maxOf(0, stroke.width) / 2)) {
        box,
        ending,
    ->
    box.merged(ending.box)
}

/**
 * Adds what the graphic covers to [target], grown by [clearance] and off by [error] at most, on the side [side].
 * It counts as filled where [isFilled].
 */
fun Graphic.addTo(target: PolygonSet, clearance: Int, error: Int, side: ErrorSide, isFilled: Boolean = fill.kind != Fill.Kind.NONE) {
    val width = maxOf(0, stroke.width) + 2 * clearance
    val isSolid = isFilled && (figure.isClosed || figure is Figure.Polygon)
    when {
        figure is Figure.Circle && isSolid -> target.addCircle(figure.center, figure.radius + width / 2, error, side)
        figure is Figure.Circle -> target.addRing(figure.center, figure.radius, width, error, side)
        figure is Figure.Rectangle && isSolid -> target.addRectangle(figure, width, error, side)
        isSolid -> figure.area(error)?.let { target.addGrown(it, width / 2, error, side) }
        else -> lines(error).forEach { target.addLine(it, width, error, side) }
    }
    for ((ending, outline) in endingOutlines()) {
        val lineWidth = if (ending.stroke.width > 0 || outline.isClosed) ending.stroke.width else maxOf(0, stroke.width)
        if (outline.isClosed) target.addGrown(outline, clearance, error, side)
        if (lineWidth > 0 || !outline.isClosed) target.addLine(outline, lineWidth + 2 * clearance, error, side)
    }
}

/** The sides of the area are exact, however large [error] is. */
private fun PolygonSet.addRectangle(rectangle: Figure.Rectangle, width: Int, error: Int, side: ErrorSide) {
    val box = Box.ofCorners(rectangle.start, rectangle.end)
    if (rectangle.cornerRadius > 0) {
        val size = Point(box.width.toInt(), box.height.toInt())
        return addRoundedRectangle(box.center, size, rectangle.cornerRadius, error, side, inflation = width / 2)
    }
    val outline = Polyline(PointList.of(box.corners()), closed = true)
    addOutline(outline)
    if (width > 0) for (i in 0 until outline.segmentCount) outline.segment(i).let { addOval(it.a, it.b, width, error, side) }
}

private fun PolygonSet.addGrown(area: Polyline, distance: Int, error: Int, side: ErrorSide) {
    val grown = PolygonSet(area.copy().apply { forgetArcs() })
    if (distance > 0) grown.inflate(if (side == ErrorSide.OUTSIDE) distance + error else distance, CornerStyle.ROUNDED, error)
    add(grown)
}

private fun PolygonSet.addLine(line: Shape, width: Int, error: Int, side: ErrorSide) {
    when (line) {
        is Polyline -> {
            line.arcs.forEach { addArc(it.withWidth(width), error, side) }
            for (i in line.indices) if (i < line.segmentCount && !line.isArcSegment(i)) addSide(line.segment(i), width, error, side)
        }
        is Ellipse -> addLine(line.toPolyline(error), width, error, side)
        is Arc -> addArc(line.withWidth(width), error, side)
        is ThickSegment -> addSide(line.segment, width, error, side)
        else -> error("not a line: $line")
    }
}

private fun PolygonSet.addSide(line: Segment, width: Int, error: Int, side: ErrorSide) = addOval(line.a, line.b, width, error, side)

/** Whether [p] is within [accuracy] of the graphic, or of its inside where that [isSolid]. */
fun Graphic.covers(p: Point, accuracy: Int, error: Int, isSolid: Boolean = fill.kind != Fill.Kind.NONE && !fill.kind.isHatched): Boolean {
    if (hasEnding) return CompoundShape(shapes(error, isSolid)).collides(p, maxOf(0, accuracy))
    val reach = accuracy + maxOf(0, stroke.width) / 2.0
    return when (figure) {
        is Figure.Circle -> isInRing((p - figure.center).toReal().length, figure.radius.toDouble(), reach, isSolid)
        is Figure.Arc -> figure.covers(p, reach, isSolid)
        is Figure.Ellipse -> figure.curve().squaredDistanceTo(p, outlineOnly = !isSolid || figure.isArc) <= reach * reach
        else -> {
            val line = figure.toPolyline(error)
            val isInside = isSolid && (figure.isClosed || figure is Figure.Polygon) && figure.area(error)?.contains(p) == true
            isInside || (0 until line.segmentCount).any { i -> line.segment(i).let { hitsSegment(p, it.a, it.b, reach.toInt()) } }
        }
    }
}

/** Whether a point at this [distance] from the centre is within [reach] of a circle, or in it where that [isSolid]. */
private fun isInRing(distance: Double, radius: Double, reach: Double, isSolid: Boolean) =
    if (isSolid) distance <= radius + reach else abs(radius - distance) <= reach

private fun Figure.Arc.covers(p: Point, reach: Double, isSolid: Boolean): Boolean {
    val isAtEnd = (p - start).toReal().length <= reach || (p - end).toReal().length <= reach
    val isAround = (Angle.between(center, p) - startAngle).normalized() <= sweep
    return isAtEnd || (isAround && isInRing((p - center).toReal().length, radius.toDouble(), reach, isSolid))
}

/** Whether [area] touches the line of the graphic, or with [whole] contains the graphic. */
fun Graphic.isIn(area: Box, whole: Boolean, accuracy: Int, error: Int): Boolean {
    val reach = area.inflated(accuracy)
    return when {
        hasEnding -> PolygonSet(reach).outline(0).picks(CompoundShape(shapes(error)), whole)
        whole -> if (figure is Figure.Segment) figure.start in reach && figure.end in reach else box in reach
        !reach.intersects(box) -> false
        figure is Figure.Circle -> reach.intersectsCircleEdge(figure.center, figure.radius, maxOf(0, stroke.width))
        else -> {
            val line = if (figure is Figure.Arc && fill.kind != Fill.Kind.NONE) figure.area(error) else figure.toPolyline(error)
            val near = reach.inflated(maxOf(0, stroke.width) / 2)
            line != null && (0 until line.segmentCount).any { i -> line.segment(i).let { near.intersects(it.a, it.b) } }
        }
    }
}

/** Whether the graphic is picked by drawing [line] around or across it. */
fun Graphic.isPickedBy(line: Polyline, whole: Boolean, error: Int): Boolean = line.picks(CompoundShape(shapes(error)), whole)

private val Graphic.hasEnding: Boolean get() = startEnding.style != LineEnding.Style.NONE || endEnding.style != LineEnding.Style.NONE

/** The lines a hatched graphic is filled with, [width] wide, and the area that they cover. */
class Hatching internal constructor(
    val lines: List<Segment>,
    val width: Int,
    private val isCrossed: Boolean,
    private val inside: PolygonSet,
    private val spacing: Int,
) {
    /** The area the lines cover, in polygons without holes. */
    val area: PolygonSet by lazy(LazyThreadSafetyMode.PUBLICATION) { if (isCrossed) grid() else strips() }

    private fun strips(): PolygonSet = PolygonSet().also { strips ->
        lines.forEach { strips.addOval(it.a, it.b, width, width, ErrorSide.INSIDE) }
        strips.fracture()
    }

    /** The inside less the squares between the lines, worked out with the lines upright. */
    private fun grid(): PolygonSet {
        val upright = inside.rotated(-EIGHTH, Point.ZERO)
        val box = upright.box
        val gap = spacing - width
        val squares = PolygonSet()
        for (x in box.left - box.left % spacing - spacing..box.right step spacing) {
            for (y in box.top - box.top % spacing - spacing..box.bottom step spacing) {
                squares.addOutline(PolygonSet(Box(x, y, x + gap, y + gap)).outline(0))
            }
        }
        upright.subtract(squares)
        upright.fracture()
        return upright.rotated(EIGHTH, Point.ZERO)
    }

    private companion object {
        val EIGHTH = Angle(45.0)
    }
}

/**
 * How the graphic is hatched with lines [width] wide and [spacing] apart, leaving out [holes]. Null where it is not hatched or
 * has no inside. Lines are further apart than asked where there would be more than a hundred.
 */
fun Graphic.hatching(width: Int, spacing: Int, error: Int, holes: PolygonSet = PolygonSet()): Hatching? {
    val slopes = when (fill.kind) {
        Fill.Kind.HATCH -> listOf(-1.0)
        Fill.Kind.REVERSE_HATCH -> listOf(1.0)
        Fill.Kind.CROSS_HATCH -> listOf(1.0, -1.0)
        else -> emptyList()
    }
    val area = if (slopes.isEmpty() || spacing <= 0) null else figure.area(error)
    val inside = PolygonSet((area ?: return null).copy().apply { forgetArcs() })
    val size = inside.box.let { maxOf(it.width, it.height) }
    val step = maxOf(spacing, if (size / spacing > MOST_LINES) (size / MOST_LINES).toInt() else 0)
    if (holes.isNotEmpty()) {
        inside.subtract(holes)
        inside.fracture()
    }
    return Hatching(inside.hatchLines(slopes, step), width, slopes.size > 1, inside, step)
}

private const val MOST_LINES = 100
