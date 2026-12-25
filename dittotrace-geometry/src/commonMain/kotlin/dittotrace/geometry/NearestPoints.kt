package dittotrace.geometry

/**
 * The points of two outlines that are nearest to each other, the first of them on this shape. Null where a shape has no
 * outline to be near to.
 */
fun Shape.nearestPoints(other: Shape): NearestPair? {
    val nearest = NearestPair()
    val pair = NearestPair()
    for (a in outlineParts()) {
        for (b in other.outlineParts()) {
            pair.set(Point.ZERO, Point.ZERO, Long.MAX_VALUE)
            findNearest(a, b, pair)
            if (pair.squaredDistance != Long.MAX_VALUE) nearest.offer(pair.first, pair.second)
        }
    }
    return nearest.takeIf { it.squaredDistance != Long.MAX_VALUE }
}

private fun Shape.outlineParts(): List<Shape> = when (this) {
    is CompoundShape -> parts.flatMap { it.outlineParts() }
    is PolygonSet -> polygons.flatMap { it.contours }
    is Ellipse -> listOf(toPolyline(Arc.FINE_ERROR))
    else -> listOf(this)
}

private fun findNearest(a: Shape, b: Shape, into: NearestPair) {
    when {
        a is Disc && b is Disc -> betweenDiscs(a, b, into)
        a is Disc && b is Rectangle -> toRectangle(a, b, into)
        a is Disc && b is Arc -> {
            b.nearestPoints(a.circle, into)
            into.swap()
        }
        a is Disc -> discToSides(a, b.sided(), into)
        a is Arc && b is Disc -> a.nearestPoints(b.circle, into)
        a is Arc && b is Arc -> a.nearestPoints(b, into)
        a is Arc -> a.nearestPoints(b.sided(), into)
        b is Disc || b is Arc -> {
            findNearest(b, a, into)
            into.swap()
            return
        }
        else -> betweenSides(a.sided(), b.sided(), into)
    }
    // The lines of thick segments were taken without their width.
    if (a is ThickSegment) into.moveFirst(a.width / 2)
    if (b is ThickSegment) into.moveSecond(b.width / 2)
}

private fun Shape.sided(): Sided = when (this) {
    is Rectangle -> outline()
    is Sided -> this
    else -> Polyline()
}

private fun NearestPair.moveFirst(distance: Int) = set(first + (second - first).resized(distance), second, squaredDistance)

private fun NearestPair.moveSecond(distance: Int) = set(first, second + (first - second).resized(distance), squaredDistance)

private fun betweenDiscs(a: Disc, b: Disc, into: NearestPair) {
    val offset = b.center - a.center
    if (offset.length == 0) {
        into.offer(a.center + Point(a.radius, 0), b.center + Point(b.radius, 0))
    } else {
        into.offer(a.center + offset.resized(a.radius), b.center - offset.resized(b.radius))
    }
}

private fun toRectangle(disc: Disc, rectangle: Rectangle, into: NearestPair) {
    val c = disc.center
    val origin = rectangle.origin
    val end = rectangle.end
    val onRectangle = Point(maxOf(origin.x, minOf(c.x, end.x)), maxOf(origin.y, minOf(c.y, end.y)))
    if (onRectangle != c) {
        into.offer(c + (onRectangle - c).resized(disc.radius), onRectangle)
        return
    }
    val toLeft = c.x - origin.x
    val toRight = end.x - c.x
    val toTop = c.y - origin.y
    val toBottom = end.y - c.y
    when (minOf(minOf(toLeft, toRight), minOf(toTop, toBottom))) {
        toLeft -> into.offer(c - Point(disc.radius, 0), Point(origin.x, c.y))
        toRight -> into.offer(c + Point(disc.radius, 0), Point(end.x, c.y))
        toTop -> into.offer(c - Point(0, disc.radius), Point(c.x, origin.y))
        else -> into.offer(c + Point(0, disc.radius), Point(c.x, end.y))
    }
}

private fun discToSides(disc: Disc, line: Sided, into: NearestPair) {
    val center = disc.center
    for (i in 0 until line.segmentCount) {
        if (line.isArcSide(i)) continue
        val side = line.segment(i)
        val near = side.nearestPoint(center)
        val direction = if (near == center) (side.b - side.a).perpendicular else near - center
        into.offer(center + direction.resized(disc.radius), near)
    }
    val pair = NearestPair()
    for (arc in line.arcs) {
        arc.nearestPoints(disc.circle, pair)
        into.offer(pair.second, pair.first, pair.squaredDistance)
    }
}

private fun betweenSides(a: Sided, b: Sided, into: NearestPair) {
    if (a.segmentCount.toLong() * b.segmentCount < LEAST_PAIRS_FOR_INDEX) {
        for (i in 0 until a.segmentCount) {
            if (a.isArcSide(i)) continue
            val mine = a.segment(i)
            for (k in 0 until b.segmentCount) if (!b.isArcSide(k)) into.offerNearest(mine, b.segment(k))
        }
    } else {
        betweenManySides(a, b, into)
    }
    val pair = NearestPair()
    for (arc in a.arcs) {
        arc.nearestPoints(b, pair)
        into.offer(pair.first, pair.second, pair.squaredDistance)
    }
    for (arc in b.arcs) {
        arc.nearestPoints(a, pair)
        into.offer(pair.second, pair.first, pair.squaredDistance)
    }
}

private fun NearestPair.offerNearest(mine: Segment, its: Segment) {
    val first = mine.nearestPoint(its)
    offer(first, its.nearestPoint(first))
}

private fun betweenManySides(a: Sided, b: Sided, into: NearestPair) {
    val index = BoxIndex.of(b.segmentCount) { k, put -> b.segment(k).let { put(it.a, it.b) } }
    val pair = NearestPair()
    var last = -1
    for (i in 0 until a.segmentCount) {
        if (a.isArcSide(i)) continue
        val mine = a.segment(i)
        // Equal distances go to the first side, as they do without an index.
        index.forEachWithin(Box.ofCorners(mine.a, mine.b), { into.squaredDistance }) { k ->
            if (b.isArcSide(k)) return@forEachWithin
            pair.set(Point.ZERO, Point.ZERO, Long.MAX_VALUE)
            pair.offerNearest(mine, b.segment(k))
            val isTie = pair.squaredDistance == into.squaredDistance && last / b.segmentCount == i
            if (pair.squaredDistance < into.squaredDistance || (isTie && k < last % b.segmentCount)) {
                into.set(pair.first, pair.second, pair.squaredDistance)
                last = i * b.segmentCount + k
            }
        }
    }
}

internal fun Arc.nearestPoints(line: Sided, into: NearestPair) {
    into.set(start, start, Long.MAX_VALUE)
    val pair = NearestPair()
    for (i in 0 until line.segmentCount) {
        if (line.isArcSide(i)) continue
        nearestPoints(line.segment(i), pair)
        into.offer(pair.first, pair.second, pair.squaredDistance)
    }
    for (arc in line.arcs) {
        nearestPoints(arc, pair)
        into.offer(pair.first, pair.second, pair.squaredDistance)
    }
}

/** The nearest points of this arc, as wide as it is, and of a thin circle. */
internal fun Arc.nearestPoints(other: Circle, into: NearestPair) {
    val mine = circle
    if (mine == other) {
        into.set(start, start, 0)
        return
    }
    mine.crossings(other).forEach {
        if (coversDirection(it)) {
            into.set(it, it, 0)
            return
        }
    }
    into.set(start, start, Long.MAX_VALUE)
    for (p in arrayOf(start, end, mine.nearestPoint(other.center))) if (coversDirection(p)) into.offer(p, other.nearestPoint(p))
    val half = width / 2
    val isTouch = into.squaredDistance < half.toLong() * half
    into.moveFirst(half)
    into.set(into.first, into.second, if (isTouch) 0 else into.first.squaredDistanceTo(into.second))
}

internal fun Arc.nearestPoints(segment: Segment, into: NearestPair) {
    val circle = circle
    circle.crossings(segment).forEach {
        if (coversDirection(it)) {
            into.set(it, it, 0)
            return
        }
    }
    into.set(start, start, Long.MAX_VALUE)
    fun offerFrom(p: Point) {
        if (coversDirection(p)) into.offer(circle.nearestPoint(p), p)
    }
    offerFrom(segment.a)
    offerFrom(segment.b)
    into.offer(start, segment.nearestPoint(start))
    into.offer(end, segment.nearestPoint(end))
    offerFrom(segment.nearestPoint(center))
    val half = width / 2
    if (into.squaredDistance < half.toLong() * half) {
        into.set(into.second, into.second, 0)
    } else {
        into.moveFirst(half)
        into.set(into.first, into.second, into.first.squaredDistanceTo(into.second))
    }
}

internal fun Arc.nearestPoints(other: Arc, into: NearestPair) {
    into.set(start, other.start, Long.MAX_VALUE)
    into.offer(start, other.start)
    into.offer(start, other.end)
    into.offer(end, other.start)
    into.offer(end, other.end)
    val mine = circle
    val its = other.circle
    for (p in arrayOf(start, end)) if (other.coversDirection(p)) into.offer(p, its.nearestPoint(p))
    for (p in arrayOf(other.start, other.end)) if (coversDirection(p)) into.offer(mine.nearestPoint(p), p)
    if (into.squaredDistance == 0L) return
    // Centres are rounded, so the distance between them is not exact either.
    val centerDistance = center.squaredDistanceTo(other.center)
    val tolerance = (minOf(radius, other.radius) / CENTER_SHARE).toLong()
    if (centerDistance >= tolerance * tolerance) {
        mine.crossings(its).forEach {
            if (coversDirection(it) && other.coversDirection(it)) {
                into.set(it, it, 0)
                return
            }
        }
        offerBetweenCircles(other, centerDistance, into)
    }
    val half = width / 2
    val otherHalf = other.width / 2
    val reach = half.toLong() + otherHalf
    val isTouch = into.squaredDistance < reach * reach
    into.moveFirst(half)
    into.moveSecond(otherHalf)
    into.set(into.first, into.second, if (isTouch) 0 else into.first.squaredDistanceTo(into.second))
}

/** Offers the nearest points of the two full circles, where the arcs reach them. */
private fun Arc.offerBetweenCircles(other: Arc, centerDistance: Long, into: NearestPair) {
    val mine = circle
    val its = other.circle
    // Of a circle inside the other, the point that is nearest to the outer one is farthest from its centre.
    val isInside = centerDistance.toDouble() < (radius - other.radius) * (radius - other.radius)
    val onMine = if (isInside && radius <= other.radius) mine.farthestPoint(other.center) else mine.nearestPoint(other.center)
    val onOther = if (isInside && radius > other.radius) its.farthestPoint(center) else its.nearestPoint(center)
    val isMineCovered = coversDirection(onMine)
    val isOtherCovered = other.coversDirection(onOther)
    if (isMineCovered && isOtherCovered) into.offer(onMine, onOther)
    if (isOtherCovered && !isMineCovered) {
        into.offer(start, onOther)
        into.offer(end, onOther)
    }
    if (isMineCovered && !isOtherCovered) {
        into.offer(onMine, other.start)
        into.offer(onMine, other.end)
    }
}

private const val CENTER_SHARE = 1000
private const val LEAST_PAIRS_FOR_INDEX = 4096L
