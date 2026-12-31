package dittotrace.geometry

/** What cuts or rounds a corner, and what is left of the two segments beside it: null where nothing is. */
class CornerCut<T>(val piece: T, val first: Segment?, val second: Segment?)

/** The end that two segments share, or null. */
fun Segment.sharedEnd(other: Segment): Point? = when {
    a == other.a || a == other.b -> a
    b == other.a || b == other.b -> b
    else -> null
}

fun Segment.otherEnd(p: Point): Point = if (a == p) b else a

/**
 * Cuts the corner of two segments that share an end, [firstSetback] along the one and [secondSetback] along the other.
 * Null where they share no end, are too short or are not to be cut at all.
 */
fun chamfer(first: Segment, second: Segment, firstSetback: Int, secondSetback: Int): CornerCut<Segment>? {
    if (firstSetback == 0 && secondSetback == 0) return null
    if (first.length < firstSetback || second.length < secondSetback) return null
    val corner = first.sharedEnd(second) ?: return null
    val firstEnd = first.otherEnd(corner)
    val secondEnd = second.otherEnd(corner)
    val from = corner + (firstEnd - corner).resized(firstSetback)
    val to = corner + (secondEnd - corner).resized(secondSetback)
    return CornerCut(Segment(from, to), segmentOrNull(firstEnd, from), segmentOrNull(secondEnd, to))
}

/** The room a round milling tool needs to clear a corner. [isNarrow]: the tool does not get in through the mouth of the arc alone. */
class Dogbone(val cut: CornerCut<Arc>, val isNarrow: Boolean)

/**
 * Widens the corner of two segments with an arc of [radius], so that a square corner fits in once it is milled. With
 * [slots], the sides of an arc with a narrow mouth go straight on until they meet the segments.
 */
fun dogbone(first: Segment, second: Segment, radius: Int, slots: Boolean): Dogbone? {
    val corner = first.sharedEnd(second) ?: return null
    if (first.angleTo(second).isHorizontal) return null
    val firstEnd = first.otherEnd(corner)
    val secondEnd = second.otherEnd(corner)
    val center = corner + bisector(corner, firstEnd, secondEnd).resized(radius)
    val circle = Circle(center, radius)
    val onFirst = circle.crossings(first).firstAwayFrom(corner) ?: return null
    val onSecond = circle.crossings(second).firstAwayFrom(corner) ?: return null
    val arc = Arc(onFirst, corner, onSecond)
    val isNarrow = abs(arc.sweep) > Angle(Angle.HALF.degrees + SWEEP_TOLERANCE)
    if (!isNarrow || !slots) {
        return Dogbone(CornerCut(arc, segmentOrNull(firstEnd, onFirst), segmentOrNull(secondEnd, onSecond)), isNarrow)
    }
    val quarter = Arc(corner.rotated(center, Angle.QUARTER), corner, corner.rotated(center, -Angle.QUARTER))
    val half = if ((arc.start - center).dot(quarter.start - center) > 0) quarter else quarter.reversed
    val inwards = center - corner
    val slotOnFirst = Ray(half.start, half.start + inwards).crossing(first) ?: return null
    val slotOnSecond = Ray(half.end, half.end + inwards).crossing(second) ?: return null
    return Dogbone(CornerCut(half, segmentOrNull(firstEnd, slotOnFirst), segmentOrNull(secondEnd, slotOnSecond)), isNarrow = true)
}

private fun segmentOrNull(a: Point, b: Point) = if (a == b) null else Segment(a, b)

/** The direction halfway between those to [first] and [second]. */
private fun bisector(corner: Point, first: Point, second: Point): Point {
    val length = maxOf((first - corner).length, (second - corner).length)
    return (first - corner).resized(length) + (second - corner).resized(length)
}

private fun PointList.firstAwayFrom(corner: Point): Point? {
    forEach { if (it.distanceTo(corner) > CROSSING_ERROR) return it }
    return null
}

private const val SWEEP_TOLERANCE = 1e-3
private const val CROSSING_ERROR = 8.0
