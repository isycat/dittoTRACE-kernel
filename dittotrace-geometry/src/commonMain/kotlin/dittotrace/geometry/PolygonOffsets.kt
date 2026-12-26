package dittotrace.geometry

import dittotrace.maths.cos
import kotlin.math.PI
import kotlin.math.abs

private const val FEWEST_SEGMENTS = 6
private const val CORNER_LIMIT = 2.0
private const val SPIKE_LIMIT = 10.0

/**
 * Moves every side out by [amount], or in where it is below zero, and joins what then overlaps. The rounding of corners is
 * at most [error] off. [mergeTouching] also joins polygons that only touch, and drops corners in line with their neighbours.
 */
fun PolygonSet.inflate(amount: Int, style: CornerStyle, error: Int, mergeTouching: Boolean = false) =
    inflateBySegments(amount, arcSegmentCount(abs(amount), error, Angle.FULL), style, mergeTouching)

fun PolygonSet.deflate(amount: Int, style: CornerStyle, error: Int) = inflate(-amount, style, error)

/** [inflate] with the number of straight lines in a full turn of a rounded corner. */
fun PolygonSet.inflateBySegments(amount: Int, segments: Int, style: CornerStyle, mergeTouching: Boolean = false) {
    if (amount == 0) {
        val arcs = ArcMarks()
        val clipper = Clipper(arcs)
        forEachOffsetContour { line, isOutline -> arcs.add(line, isOutline, clipper::addSubject) }
        takeUnion(clipper, mergeTouching, arcs)
        return
    }
    val offset = offset(amount, segments, style)
    forEachOffsetContour { line, isOutline -> offset.addRing(line.oriented(isOutline).points) }
    takeOffset(offset, mergeTouching)
}

private inline fun PolygonSet.forEachOffsetContour(action: (Polyline, Boolean) -> Unit) {
    for (polygon in polygons) polygon.contours.forEachIndexed { i, line -> if (i == 0 || !isStray(polygon, line)) action(line, i == 0) }
}

/** Whether no outline as large as this hole holds any of it. Its own outline mostly does. */
private fun PolygonSet.isStray(owner: Polygon, hole: Polyline): Boolean {
    if (owner.outline.holdsPartOf(hole)) return false
    if (hole.area == 0.0) return false
    return polygons.none { it !== owner && it.outline.box.intersects(hole.box) && it.outline.holdsPartOf(hole) }
}

private fun Polyline.holdsPartOf(hole: Polyline): Boolean {
    if (area < hole.area) return false
    var isAllOnEdge = true
    hole.points.forEach { p ->
        when (points.sideOf(p)) {
            Side.INSIDE -> return true
            Side.OUTSIDE -> isAllOnEdge = false
            Side.ON -> Unit
        }
    }
    return isAllOnEdge
}

private fun offset(amount: Int, segments: Int, style: CornerStyle) = PolygonOffset(
    amount.toDouble(),
    when (style) {
        CornerStyle.SPIKED, CornerStyle.CHAMFERED_ACUTE, CornerStyle.ROUNDED_ACUTE -> JoinType.MITER
        CornerStyle.CHAMFERED -> JoinType.SQUARE
        CornerStyle.ROUNDED -> JoinType.ROUND
    },
    miterLimit = if (style == CornerStyle.SPIKED) SPIKE_LIMIT else CORNER_LIMIT,
    arcTolerance = abs(amount.toDouble()) * (1.0 - cos(PI / maxOf(segments, FEWEST_SEGMENTS))),
)

private fun PolygonSet.takeOffset(offset: PolygonOffset, mergeTouching: Boolean) {
    val clipper = Clipper()
    clipper.input.ensureRoom(offset.rings.sumOf { it.size })
    offset.rings.forEach { clipper.addSubject(it) }
    takeUnion(clipper, mergeTouching)
}

/** Joining a second time what the first union gives also joins what only touches. */
private fun PolygonSet.takeUnion(clipper: Clipper, mergeTouching: Boolean, arcs: ArcMarks? = null) {
    clipper.keepInLine = false
    if (!mergeTouching) {
        take(clipper.tree(ClipType.UNION, FillRule.POSITIVE), arcs)
        return
    }
    val merger = Clipper(arcs)
    merger.keepInLine = false
    val paths = clipper.paths(ClipType.UNION, FillRule.POSITIVE)
    merger.input.ensureRoom(paths.sumOf { it.points.size })
    paths.forEach { merger.addSubject(it.points, it.marks) }
    take(merger.tree(ClipType.UNION, FillRule.POSITIVE), arcs)
}

/** Makes this set the strip along [line] that is [amount] wide on each side, with straight ends. */
fun PolygonSet.setToStrip(line: Polyline, amount: Int, style: CornerStyle, error: Int, mergeTouching: Boolean = false) {
    val offset = offset(abs(amount), arcSegmentCount(abs(amount), error, Angle.FULL), style)
    offset.addLine(line.oriented(true).points)
    takeOffset(offset, mergeTouching)
}

/** Makes this set the area that [lines] wind around, or with [evenOdd] the area they wind around an odd number of times. */
fun PolygonSet.setToArea(lines: List<Polyline>, evenOdd: Boolean = false) {
    val clipper = Clipper()
    lines.forEach { clipper.addSubject(it.points) }
    take(clipper.tree(ClipType.UNION, if (evenOdd) FillRule.EVEN_ODD else FillRule.NON_ZERO))
}
