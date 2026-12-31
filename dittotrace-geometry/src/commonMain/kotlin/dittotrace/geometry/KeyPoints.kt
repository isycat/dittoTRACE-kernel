package dittotrace.geometry

/** What a point of a shape is to someone who draws. */
enum class KeyPointKind { CENTER, END, MIDDLE, QUADRANT, CORNER }

data class KeyPoint(val at: Point, val kind: KeyPointKind)

/** The points of a thick segment that drawing snaps to. */
fun ThickSegment.keyPoints(): List<KeyPoint> {
    val radius = width / 2
    val reach = (segment.length + width) / 2
    val toCap = reach - radius
    // The points are those of an upright shape around zero, turned into place at the end.
    val rotation = Angle.of(segment.b - segment.a) - Angle.QUARTER
    val points = mutableListOf<KeyPoint>()
    fun add(kind: KeyPointKind, vararg places: Pair<Int, Int>) = places.forEach { (x, y) -> points.add(KeyPoint(Point(x, y), kind)) }
    add(KeyPointKind.CENTER, 0 to 0)
    add(KeyPointKind.MIDDLE, radius to 0, -radius to 0)
    add(if (rotation.isCardinal) KeyPointKind.QUADRANT else KeyPointKind.END, 0 to reach, 0 to -reach)
    add(KeyPointKind.CENTER, 0 to toCap, 0 to -toCap)
    add(KeyPointKind.END, radius to toCap, radius to -toCap, -radius to toCap, -radius to -toCap)
    if (!rotation.isCardinal) {
        val cap = Point(0, toCap)
        for (turn in listOf(rotation - Angle.QUARTER, rotation)) {
            val outwards = Point(0, radius).rotated(turn.normalized90())
            points.add(KeyPoint(cap + outwards, KeyPointKind.QUADRANT))
            points.add(KeyPoint(-cap - outwards, KeyPointKind.QUADRANT))
        }
    }
    return points.map { KeyPoint(it.at.rotated(-rotation) + center, it.kind) }
}

/** The centre of the circle, if [withCenter], and its rightmost, topmost, leftmost and lowest points. */
fun Circle.keyPoints(withCenter: Boolean): List<KeyPoint> = buildList {
    if (withCenter) add(KeyPoint(center, KeyPointKind.CENTER))
    for (offset in listOf(Point(0, radius), Point(radius, 0), Point(0, -radius), Point(-radius, 0))) {
        add(KeyPoint(center + offset, KeyPointKind.QUADRANT))
    }
}

/** The outline of a thick segment, with real arcs at its ends. */
fun ThickSegment.outline(): Polyline {
    val side = (segment.b - segment.a).rotated(Angle.QUARTER).resized(width / 2)
    val line = Polyline(closed = true)
    line.add(segment.a - side)
    line.add(Arc.about(segment.a, segment.a - side, Angle.HALF))
    line.add(segment.b + side)
    line.add(Arc.about(segment.b, segment.b + side, Angle.HALF))
    return line
}

/** The corners of a polygon with [count] equal sides around [center], from [first] on. */
fun regularPolygon(center: Point, count: Int, first: Point): PointList {
    val offset = first.toReal() - center.toReal()
    return PointList.of(List(count) { (offset.rotated(Angle.FULL / count.toDouble() * it.toDouble()) + center.toReal()).rounded() })
}

/** The part of drawing that a selection line picks: everything it touches or, for a closed line and [wholeOnly], what is all inside. */
fun Polyline.picks(shape: Shape, wholeOnly: Boolean): Boolean {
    if (!isClosed) return touchesEdgeOf(shape)
    if (!wholeOnly) return shape.collides(this)
    val parts = if (shape is CompoundShape) shape.parts else listOf(shape)
    return parts.all { it.collides(this) } && !touchesEdgeOf(shape)
}

private fun Polyline.touchesEdgeOf(shape: Shape): Boolean {
    forEachSegment { if (shape.collides(it, 0, null)) return true }
    return false
}
