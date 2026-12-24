package dittotrace.geometry

/** The corners of the smallest convex outline around [points], anticlockwise for y upwards; empty for fewer than two points. */
fun convexHull(points: PointList): PointList {
    if (points.size < 2) return PointList()
    val sorted = points.copy().also { it.sort() }
    val hull = PointList(points.size + 1)
    fun add(p: Point, least: Int) {
        while (hull.size >= least && turn(hull[hull.size - 2], hull.last(), p) <= 0) hull.removeLast()
        hull.add(p)
    }
    sorted.forEach { add(it, 2) }
    val lower = hull.size + 1
    for (i in sorted.size - 2 downTo 0) add(sorted[i], lower)
    if (hull.size > 1 && hull.first() == hull.last()) hull.removeLast()
    return hull
}

/** The convex hull of all outlines. */
fun PolygonSet.convexHull(): PointList {
    val points = PointList()
    polygons.forEach { points.addAll(it.outline.points) }
    return convexHull(points)
}

private fun turn(a: Point, b: Point, c: Point): Int =
    wideCross(b.x.toLong() - a.x, b.y.toLong() - a.y, c.x.toLong() - a.x, c.y.toLong() - a.y).sign

/**
 * The smallest outline with sides along the axes that has all [boxes] in it and that every row and column cuts at most
 * once. Parts that would hang together by less than [bridgeWidth] are joined by a corridor that wide.
 */
fun orthogonalHull(boxes: List<Box>, bridgeWidth: Int): Polyline {
    val columns = columnsOf(boxes)
    if (columns.size < 2) return Polyline()
    val width = maxOf(1, bridgeWidth)
    val box = boxes.fold(Box.EMPTY, Box::merged).inflated(width)
    // Clipping passes over joins shorter than two units, so everything is made larger where there is room for it.
    val scale = if (maxOf(box.width, box.height) < Int.MAX_VALUE / SPREAD) SPREAD else 1
    val origin = if (scale == 1) Point.ZERO else box.origin
    val area = PolygonSet()
    fun add(left: Int, top: Int, right: Int, bottom: Int) {
        val corners = Box.ofCorners((Point(left, top) - origin) * scale, (Point(right, bottom) - origin) * scale)
        area.addOutline(Rectangle(corners).outline())
    }
    var last: Span? = null
    var lastEnd = 0
    for (i in 0 until columns.size - 1) {
        val left = columns[i]
        val right = columns[i + 1]
        // A place is in the hull where boxes are above and below it on both sides.
        val span = Span(maxOf(left.fromLeft.top, right.fromRight.top), minOf(left.fromLeft.bottom, right.fromRight.bottom))
        if (span.height <= 0) continue
        add(left.x, span.top, right.x, span.bottom)
        val before = last
        if (before != null && (lastEnd < i || minOf(before.bottom, span.bottom).toLong() - maxOf(before.top, span.top) < width)) {
            val isBelow = span.top.toLong() + span.bottom > before.top.toLong() + before.bottom
            val band = if (isBelow) before.bottom - width else before.top
            val leg = if (isBelow) span.top else span.bottom - width
            add(columns[lastEnd].x - width, band, left.x + width, band + width)
            add(left.x, minOf(band, leg), left.x + width, maxOf(band, leg) + width)
        }
        last = span
        lastEnd = i + 1
    }
    area.simplify()
    val outline = area.polygons.maxByOrNull { it.outline.area }?.outline ?: return Polyline()
    // The least point is a corner for certain; simplifying does not drop the point it starts from.
    outline.points.rotateLeft(outline.points.indices.minBy { outline.points[it] })
    outline.simplify()
    outline.points.indices.forEach { outline.points[it] = outline.points[it] / scale + origin }
    return outline
}

private const val SPREAD = 4

private class Span(val top: Int, val bottom: Int) {
    val height: Long get() = bottom.toLong() - top

    fun merged(other: Span) = Span(minOf(top, other.top), maxOf(bottom, other.bottom))
}

/** A side of some boxes, with how far up and down the boxes on either side of it reach. */
private class HullColumn(val x: Int, val fromLeft: Span, val fromRight: Span)

private fun columnsOf(boxes: List<Box>): List<HullColumn> {
    val spans = boxes.flatMap { box -> Span(box.top, box.bottom).let { listOf(box.left to it, box.right to it) } }
        .groupBy({ it.first }, { it.second })
        .mapValues { (_, spans) -> spans.reduce(Span::merged) }
    val xs = spans.keys.sorted()
    if (xs.isEmpty()) return emptyList()
    val own = xs.map { spans.getValue(it) }
    val fromLeft = own.runningReduce(Span::merged)
    val fromRight = own.asReversed().runningReduce(Span::merged).asReversed()
    return xs.indices.map { HullColumn(xs[it], fromLeft[it], fromRight[it]) }
}
