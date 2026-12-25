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
    val corner = first.sharedEnd(second)
    if (corner == null || first.angleTo(second).isHorizontal) return null
    val firstEnd = first.otherEnd(corner)
    val secondEnd = second.otherEnd(corner)
    val circle = Circle(corner + bisector(corner, firstEnd, secondEnd).resized(radius), radius)
    val arc = circle.arcAt(corner, first, second) ?: return null
    val isNarrow = abs(arc.sweep) > Angle(Angle.HALF.degrees + SWEEP_TOLERANCE)
    val cut = if (isNarrow && slots) {
        slotted(arc, circle.center, first, second)
    } else {
        CornerCut(arc, segmentOrNull(firstEnd, arc.start), segmentOrNull(secondEnd, arc.end))
    }
    return cut?.let { Dogbone(it, isNarrow) }
}

/** The part of a circle through [corner] that is between the two lines that leave there. */
private fun Circle.arcAt(corner: Point, first: Segment, second: Segment): Arc? {
    val onFirst = crossings(first).firstAwayFrom(corner) ?: return null
    val onSecond = crossings(second).firstAwayFrom(corner) ?: return null
    return Arc(onFirst, corner, onSecond)
}

/** Half a circle with straight sides on to the lines, for a corner so narrow that the [arc] alone would leave no way in. */
private fun slotted(arc: Arc, center: Point, first: Segment, second: Segment): CornerCut<Arc>? {
    val corner = arc.mid
    val quarter = Arc(corner.rotated(center, Angle.QUARTER), corner, corner.rotated(center, -Angle.QUARTER))
    val half = if ((arc.start - center).dot(quarter.start - center) > 0) quarter else quarter.reversed
    val inwards = center - corner
    val onFirst = Ray(half.start, half.start + inwards).crossing(first) ?: return null
    val onSecond = Ray(half.end, half.end + inwards).crossing(second) ?: return null
    return CornerCut(half, segmentOrNull(first.otherEnd(corner), onFirst), segmentOrNull(second.otherEnd(corner), onSecond))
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
