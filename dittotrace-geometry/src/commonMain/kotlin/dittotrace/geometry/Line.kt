package dittotrace.geometry

/** The endless line through the two ends of [through]. */
data class Line(val through: Segment) : Curve {
    constructor(a: Point, b: Point) : this(Segment(a, b))

    fun crossing(segment: Segment): Point? = segment.crossing(through, endless = true)?.takeIf { segment.contains(it) }

    fun crossing(other: Line): Point? = other.through.crossing(through, endless = true)

    fun nearestPoint(p: Point): Point = through.lineProjection(p)

    fun distanceTo(p: Point): Int = through.lineDistance(p)

    /** The part inside [box], or null where the line misses it or only touches a corner. */
    fun clipped(box: Box): Segment? {
        val (first, second) = twoDistinct(box.sides()) { crossing(it) }
        return if (first == null || second == null) null else Segment(first, second)
    }
}

/** The half of a line that starts at [start] and goes on through [through]. */
data class Ray(val start: Point, val through: Point) : Curve {
    constructor(segment: Segment) : this(segment.a, segment.b)

    val segment: Segment get() = Segment(start, through)

    /** Whether [p] is on the ray, to within a unit. */
    fun contains(p: Point): Boolean = isAhead(p) && segment.lineDistance(p) <= 1

    fun crossing(other: Segment): Point? =
        other.crossing(segment, endless = true)?.takeIf { isAhead(it) && other.contains(it) }

    fun crossing(other: Ray): Point? =
        segment.crossing(other.segment, endless = true)?.takeIf { isAhead(it) && other.isAhead(it) }

    fun nearestPoint(p: Point): Point = if (segment.position(p) < 0) start else segment.lineProjection(p)

    /** The part inside [box], or null where the ray misses it. */
    fun clipped(box: Box): Segment? {
        val (first, second) = twoDistinct(box.sides()) { crossing(it) }
        return when {
            first != null && second != null -> Segment(first, second)
            first != null && first != start -> Segment(start, first)
            else -> null
        }
    }

    /** Whether [p] is in the same quarter of the plane, seen from the start, as the ray itself. */
    private fun isAhead(p: Point): Boolean {
        val direction = through - start
        val offset = p - start
        return (direction.x >= 0) == (offset.x >= 0) && (direction.y >= 0) == (offset.y >= 0)
    }
}

/** The sides of a box from the top left corner on, clockwise on screen. */
fun Box.sides(): List<Segment> = corners().let { corners -> List(corners.size) { Segment(corners[it], corners[(it + 1) % corners.size]) } }

private inline fun twoDistinct(sides: List<Segment>, crossing: (Segment) -> Point?): Pair<Point?, Point?> {
    var first: Point? = null
    var second: Point? = null
    for (side in sides) {
        val at = crossing(side) ?: continue
        if (first == null || at == first) first = at else second = at
    }
    return first to second
}
