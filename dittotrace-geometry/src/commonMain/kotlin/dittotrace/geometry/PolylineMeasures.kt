package dittotrace.geometry

/** The length along the line to [p], on the segment [index] or the first one that passes [p]; -1 where none does. */
fun Polyline.lengthTo(p: Point, index: Int = -1): Int {
    var sum = 0
    for (i in 0 until segmentCount) {
        val segment = segment(i)
        val here = when {
            index < 0 -> segment.contains(p)
            index == segmentCount -> i == segmentCount - 1
            else -> i == index
        }
        if (here) return sum + (p - segment.a).length
        sum += segment.length
    }
    return -1
}

/** The point [distance] along the line, or its end where that is past it. */
fun Polyline.pointAlong(distance: Int): Point {
    if (distance == 0) return points.first()
    var sum = 0
    for (i in 0 until segmentCount) {
        val segment = segment(i)
        val length = segment.length
        if (sum + length >= distance) return segment.a + (segment.b - segment.a).resized(distance - sum)
        sum += length
    }
    return points.last()
}

/** Offers the pair of [p] and the place nearest to it on the first of the sides that are nearest. */
internal fun Polyline.offerNearest(p: Point, best: NearestPair) =
    offerNearest(best, Box.ofCorners(p, p), { it.squaredDistanceTo(p) }) { side, squared ->
        best.set(p, side.nearestPoint(p), squared)
    }

/** Offers the pair of places, on [segment] and here, that are nearest to each other. */
internal fun Polyline.offerNearest(segment: Segment, best: NearestPair) =
    offerNearest(best, Box.ofCorners(segment.a, segment.b), { it.squaredDistanceTo(segment) }) { side, squared ->
        val here = side.nearestPoint(segment)
        best.set(segment.nearestPoint(here), here, squared)
    }

private inline fun Polyline.offerNearest(best: NearestPair, box: Box, distance: (Segment) -> Long, take: (Segment, Long) -> Unit) {
    val index = indexedSides()
    var least = best.squaredDistance
    var nearest = -1
    if (index == null) {
        for (i in 0 until segmentCount) {
            val squared = distance(segment(i))
            if (squared >= least) continue
            least = squared
            nearest = i
        }
    } else {
        index.forEachWithin(box, { least }) { i ->
            val squared = distance(segment(i))
            if (squared < least || (squared == least && i < nearest)) {
                least = squared
                nearest = i
            }
        }
    }
    if (nearest >= 0) take(segment(nearest), least)
}

fun Polyline.isOnEdge(p: Point, accuracy: Int = 0): Boolean = edgeAt(p, accuracy) >= 0

/** The first segment that passes within [accuracy] of [p], or -1. */
fun Polyline.edgeAt(p: Point, accuracy: Int = 0): Int {
    val squared = (accuracy + 1L) * (accuracy + 1L)
    if (points.size == 1) return if (points[0].squaredDistanceTo(p) <= squared) 0 else -1
    for (i in 0 until segmentCount) {
        val segment = segment(i)
        if (segment.a == p || segment.b == p || segment.squaredDistanceTo(p) <= squared) return i
    }
    return -1
}

/** Whether the line passes within [distance] of [p]. */
fun Polyline.isNear(p: Point, distance: Int): Boolean {
    if (points.size == 1) return points[0].distanceTo(p) <= distance
    for (i in 0 until segmentCount) {
        val segment = segment(i)
        if (segment.a == p || segment.b == p || segment.distanceTo(p) <= distance) return true
    }
    return false
}

/** The first of the segments nearest to [p]. */
fun Polyline.nearestSegment(p: Point): Int {
    var least = Int.MAX_VALUE
    var nearest = 0
    for (i in 0 until segmentCount) {
        val distance = segment(i).distanceTo(p)
        if (distance < least) {
            least = distance
            nearest = i
        }
    }
    return nearest
}

/** The point of the line nearest to [p]. Without [allowInsideArcs], one on an arc is moved to the arc's nearer end. */
fun Polyline.nearestPoint(p: Point, allowInsideArcs: Boolean = true): Point {
    if (isEmpty()) return Point.ZERO
    if (points.size == 1) return points[0]
    val nearest = nearestSegment(p)
    val segment = segment(nearest)
    if (allowInsideArcs || nearest == 0 || !isArcSegment(nearest)) return segment.nearestPoint(p)
    val end = if ((segment.a - p).length > (segment.b - p).length) nearest + 1 else nearest
    if (end < size && (isArcStart(end) || isArcEnd(end))) return points[end]
    val arc = arcs[arcIndex(nearest)]
    return if ((arc.start - p).length > (arc.end - p).length) arc.end else arc.start
}

/** The point of the line, among those it is made of, nearest to the endless line through [line]. */
fun Polyline.nearestCornerTo(line: Segment): Point {
    var least = Int.MAX_VALUE
    var nearest = Point.ZERO
    points.forEach {
        val distance = line.lineDistance(it)
        if (distance < least) {
            least = distance
            nearest = it
        }
    }
    return nearest
}
