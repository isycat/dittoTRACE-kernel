package dittotrace.geometry

/** How far a segment's box reaches so that points that count as on it are in it. */
private const val TOUCH_REACH = 2

fun Polyline.crosses(segment: Segment): Boolean {
    val box = Box.ofCorners(segment.a, segment.b)
    for (i in 0 until segmentCount) {
        val side = segment(i)
        if (box.intersects(Box.ofCorners(side.a, side.b)) && side.crosses(segment)) return true
    }
    return false
}

fun Polyline.crosses(other: Polyline): Boolean = crossings(other).isNotEmpty()

/** Where the line meets [segment], in order from its first end. */
fun Polyline.crossings(segment: Segment): List<PolylineCrossing> {
    val found = mutableListOf<PolylineCrossing>()
    for (i in 0 until segmentCount) {
        val at = segment(i).crossing(segment) ?: continue
        found.add(PolylineCrossing(at, i, -1))
    }
    found.sortBy { it.at.squaredDistanceTo(segment.a) }
    return found
}

/**
 * Where the two lines meet, in the order of this one. Where they run along each other, the ends of what they share
 * are found, unless [properOnly] leaves those out.
 */
fun Polyline.crossings(other: Polyline, properOnly: Boolean = false): List<PolylineCrossing> {
    val found = mutableListOf<PolylineCrossing>()
    if (segmentCount == 0 || other.segmentCount == 0) return found
    val reach = other.points.box
    val sides = Array(other.segmentCount) { other.segment(it) }
    val order = sides.indices.sortedBy { minOf(sides[it].a.x, sides[it].b.x) }
    for (i in 0 until segmentCount) {
        val mine = segment(i)
        val box = Box.ofCorners(mine.a, mine.b)
        if (!box.intersects(reach)) continue
        for (k in order) {
            val its = sides[k]
            if (minOf(its.a.x, its.b.x) > box.right) break
            if (maxOf(its.a.x, its.b.x) < box.left || maxOf(its.a.y, its.b.y) < box.top ||
                minOf(its.a.y, its.b.y) > box.bottom
            ) {
                continue
            }
            found.addCrossings(mine, i, its, k, properOnly)
        }
    }
    return found
}

private fun MutableList<PolylineCrossing>.addCrossings(mine: Segment, i: Int, its: Segment, k: Int, properOnly: Boolean) {
    if (!properOnly && mine.isInLineWith(its)) {
        if (mine.contains(its.a)) add(PolylineCrossing(its.a, i, k, isTheirCorner = true))
        if (mine.contains(its.b)) add(PolylineCrossing(its.b, i, k + 1, isTheirCorner = true))
        if (its.contains(mine.a)) add(PolylineCrossing(mine.a, i, k, isOurCorner = true))
        if (its.contains(mine.b)) add(PolylineCrossing(mine.b, i + 1, k, isOurCorner = true))
        return
    }
    val at = mine.crossing(its) ?: return
    add(
        PolylineCrossing(
            at,
            if (at == mine.b) i + 1 else i,
            if (at == its.b) k + 1 else k,
            isOurCorner = at == mine.a || at == mine.b,
            isTheirCorner = at == its.a || at == its.b,
        ),
    )
}

/** The first place where the line touches or crosses itself, by the order of its segments, or null. */
fun Polyline.selfCrossing(): PolylineCrossing? {
    val count = segmentCount
    if (count < 2) return null
    val order = (0 until count).sortedBy { minOf(points[it].x, segment(it).b.x) }
    var best: PolylineCrossing? = null
    val active = mutableListOf<Int>()
    for (k in order) {
        val side = segment(k)
        val left = minOf(side.a.x, side.b.x) - TOUCH_REACH
        active.removeAll { maxOf(points[it].x, segment(it).b.x) < left }
        for (other in active) {
            val first = minOf(k, other)
            val second = maxOf(k, other)
            val known = best
            val isLater = known != null && (first > known.ours || (first == known.ours && second > known.theirs))
            if (isLater) continue
            selfCrossing(first, second)?.let { best = it }
        }
        active.add(k)
    }
    return best
}

private fun Polyline.selfCrossing(first: Int, second: Int): PolylineCrossing? {
    val a = segment(first)
    val b = segment(second)
    val boxes = Box.ofCorners(a.a, a.b).inflated(TOUCH_REACH)
    if (!boxes.intersects(Box.ofCorners(b.a, b.b))) return null
    val meetAtStart = isClosed && first == 0 && second == segmentCount - 1
    val at = if (first + 1 != second && a.contains(b.a)) {
        b.a
    } else if (!meetAtStart && a.contains(b.b)) {
        b.b
    } else {
        a.crossing(b, ignoreEnds = true)
    }
    return at?.let { PolylineCrossing(it, first, second) }
}

/** [selfCrossing] with arcs taken as arcs and not as their straight lines. */
fun Polyline.selfCrossingWithArcs(): PolylineCrossing? {
    if (arcs.isEmpty()) return selfCrossing()
    val starts = mutableListOf<Int>()
    var next = 0
    while (next != -1) {
        starts.add(next)
        next = nextShape(next)
    }
    fun boxOf(index: Int) = arcIndex(index).let { arc ->
        if (arc == Polyline.NO_ARC) segment(index).let { Box.ofCorners(it.a, it.b) } else arcs[arc].box
    }
    val boxes = starts.map { boxOf(it) }
    for (i in starts.indices) {
        for (k in i + 1 until starts.size) {
            if (!boxes[i].intersects(boxes[k])) continue
            val first = starts[i]
            val second = starts[k]
            val firstArc = arcIndex(first)
            val secondArc = arcIndex(second)
            val at = when {
                firstArc == Polyline.NO_ARC && secondArc == Polyline.NO_ARC -> selfCrossing(first, second)?.at
                secondArc == Polyline.NO_ARC -> crossingOf(arcs[firstArc], segment(second))
                firstArc == Polyline.NO_ARC -> crossingOf(arcs[secondArc], segment(first))
                else -> crossingOf(arcs[firstArc], arcs[secondArc])
            }
            if (at != null) return PolylineCrossing(at, first, second)
        }
    }
    return null
}

private fun Polyline.crossingOf(arc: Arc, segment: Segment): Point? {
    val contact = Contact()
    arc.circle.crossings(segment).forEach {
        val shared = (arc.end == segment.a && isClose(it, segment.a)) || (segment.b == arc.start && isClose(it, segment.b))
        if (!shared && arc.collides(it, 0, contact)) return contact.at
    }
    return null
}

private fun Polyline.crossingOf(first: Arc, second: Arc): Point? {
    first.crossings(second).forEach {
        val shared = (first.end == second.start && isClose(it, first.end)) || (second.end == first.start && isClose(it, second.end))
        if (!shared) return it
    }
    return null
}

private fun Polyline.isClose(a: Point, b: Point) = a.squaredDistanceTo(b) <= 2
