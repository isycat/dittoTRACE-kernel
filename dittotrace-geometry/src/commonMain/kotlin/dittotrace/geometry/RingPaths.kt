package dittotrace.geometry

internal fun ClipRings.pathOf(start: Int): MarkedPath? {
    if (!isProper(start)) return null
    var count = 0
    forEachPoint(start) { count++ }
    val points = PointList(count)
    val pathMarks = if (marks == null) null else IntList(count)
    val first = next[start]
    var op = first
    do {
        val p = point(op)
        if (points.isEmpty() || p != points.last()) {
            points.add(p)
            pathMarks?.add(mark[op])
        }
        op = next[op]
    } while (op != first)
    return MarkedPath(points, pathMarks)
}

/** The ring's points, cleaned as far as it takes to see which side of another ring they are on. */
internal fun ClipRings.cleanedPoints(start: Int): PointList {
    fun inLine(before: Point, p: Point, after: Point) = (p.x == after.x && p.x == before.x) || (p.y == after.y && p.y == before.y)
    var op = start
    while (next[op] != start && inLine(point(previous[op]), point(op), point(next[op]))) op = next[op]
    val points = PointList()
    points.add(point(op))
    op = next[op]
    while (op != start) {
        if (!inLine(points.last(), point(op), point(next[op]))) points.add(point(op))
        op = next[op]
    }
    return points
}

internal fun ClipRings.isHeld(ring: Ring): Boolean {
    if (ring.points == NONE) return false
    if (ring.isBuilt) return true
    clean(ring)
    if (ring.points == NONE) return false
    val path = pathOf(ring.points) ?: return false
    ring.path = path
    ring.box = path.points.box
    return true
}
