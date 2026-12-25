package dittotrace.geometry

/** Drops points that repeat the one before, keeping at least two. */
fun Polyline.removeDuplicates() {
    if (dropDuplicates()) changed()
}

private fun Polyline.dropDuplicates(): Boolean {
    if (points.size < LEAST_TO_TIDY) return false
    if (points.size == LEAST_TO_TIDY) {
        if (points[0] == points[1] || points[1] == points[2]) remove(1)
        return false
    }
    var kept = 0
    var i = 0
    val marks = marks
    while (i < points.size) {
        var j = i + 1
        while (j < points.size && areAlike(i, j)) j++
        if (marks != null) marks[kept] = if (marks[i] == Polyline.NO_ARCS) marks[j - 1] else marks[i]
        points[kept++] = points[i]
        i = j
    }
    points.truncate(kept)
    marks?.truncate(kept)
    return true
}

/** Drops points that are within [tolerance] of a straight line between the ones kept. Arcs stay as they are. */
fun Polyline.simplify(tolerance: Int = 0) {
    val count = points.size
    if (count < LEAST_TO_TIDY) return
    val keptPoints = PointList(count)
    val keptMarks = if (marks == null) null else PointList(count)
    fun keep(index: Int) {
        keptPoints.add(points[index])
        keptMarks?.add(mark(index))
    }
    var start = 0
    while (start < count) {
        keep(start)
        if (!isClosed && start == count - 2) break
        val end = endOfStraight(start, tolerance)
        if (end == (start + 2) % count) {
            start++
        } else {
            val next = (end + count - 1) % count
            if (next <= start) break
            start = next
        }
    }
    if (keptPoints.size == 1 || (!isClosed && points.last() != keptPoints.last())) keep(count - 1)
    points.clear()
    points.addAll(keptPoints)
    marks = keptMarks
    changed()
}

private fun Polyline.isStraightBetween(start: Int, end: Int, tolerance: Int): Boolean {
    val count = points.size
    var i = (start + 1) % count
    while (i != end) {
        if (mark(i).x != Polyline.NO_ARC || !hitsSegment(points[i], points[start], points[end], tolerance)) return false
        i = (i + 1) % count
    }
    return true
}

/**
 * Drops repeated points and, unless [keepInLine], the ones in line with their neighbours. It goes through the points
 * once and measures each against the last one kept, which the router's results depend on.
 */
fun Polyline.simplifyOnce(keepInLine: Boolean = false): Polyline {
    if (!dropDuplicates()) return this
    changed()
    val from = points.copy()
    val fromMarks = marks?.copy()
    val count = from.size
    points.clear()
    marks?.clear()
    fun keep(index: Int) {
        points.add(from[index])
        if (fromMarks != null) marks?.add(fromMarks[index])
    }
    fun isFree(index: Int) = fromMarks == null || fromMarks[index] == Polyline.NO_ARCS
    var i = 0
    while (i < count - 2) {
        val n = if (!keepInLine && isFree(i) && isFree(i + 1)) from.lastInLine(i) else i
        keep(i)
        i = maxOf(i, n)
        if (n == count - 2) {
            keep(count - 1)
            return this
        }
        i++
    }
    if (count > 1) keep(count - 2)
    keep(count - 1)
    return this
}

/** Whether two points are at one place, and on the same arcs where both are on any. */
private fun Polyline.areAlike(i: Int, k: Int): Boolean =
    points[i] == points[k] && (mark(i) == mark(k) || mark(i) == Polyline.NO_ARCS || mark(k) == Polyline.NO_ARCS)

/** The first point after [start] that a straight line from there does not reach past all points between. */
private fun Polyline.endOfStraight(start: Int, tolerance: Int): Int {
    var end = (start + 2) % points.size
    fun isInReach() = end != start && (end > start || isClosed)
    while (isInReach() && isStraightBetween(start, end, tolerance)) end = (end + 1) % points.size
    return end
}

/** The last index from which the next two points are in line with the point at [from]. */
private fun PointList.lastInLine(from: Int): Int {
    val start = this[from]
    var n = from
    while (n < size - 2) {
        val reach = Segment(start, this[n + 2])
        if (reach.lineDistance(this[n + 1]) > 1 && !reach.isInLineWith(Segment(start, this[n + 1]))) break
        n++
    }
    return n
}
