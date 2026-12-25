package dittotrace.geometry

/**
 * Calls [action] once with each two of [points] that are neighbours: those a Delaunay triangulation joins, or those next to
 * each other where all points are in line. No two points may be the same, and they must be in the order of [Point.compareTo].
 */
fun forEachNeighbours(points: PointList, action: (Int, Int) -> Unit) {
    val first = (2 until points.size).firstOrNull { orientation(points[0], points[1], points[it]) != 0 }
    if (first == null) {
        for (i in 1 until points.size) action(i - 1, i)
        return
    }
    Delaunay(points).apply { build(first) }.forEachEdge(action)
}

/**
 * Adds point after point from left to right, joining each to the part of the hull it sees, and turns edges over until no
 * point is in the circle of a triangle. Edge `e` goes from `starts[e]` to the start of the next edge of its triangle, anticlockwise
 * where y points up, and `twins[e]` is the same edge the other way round in the triangle beyond it.
 */
private class Delaunay(private val points: PointList) {
    private val starts = IntArray(6 * points.size)
    private val twins = IntArray(6 * points.size) { NONE }
    private var end = 0
    private val hullNext = IntArray(points.size)
    private val hullBefore = IntArray(points.size)

    /** The edge of the hull that starts at a point. */
    private val hullEdge = IntArray(points.size) { NONE }
    private val unchecked = IntList()

    /** The points before [first] are in line and it is not. */
    fun build(first: Int) {
        val isLeft = orientation(points[0], points[1], points[first]) > 0
        val line = if (isLeft) IntArray(first) { it } else IntArray(first) { first - 1 - it }
        var before = NONE
        for (i in 1 until first) {
            val edge = addTriangle(line[i - 1], line[i], first)
            link(line[i - 1], line[i], edge)
            if (before == NONE) link(first, line[0], edge + 2) else join(before, edge + 2)
            before = edge + 1
        }
        link(line.last(), first, before)
        for (i in first + 1 until points.size) add(i)
    }

    private fun add(point: Int) {
        var left = point - 1
        var right = left
        var fromLeft = NONE
        var toRight = NONE
        while (sees(point, right)) {
            val next = hullNext[right]
            val edge = addTriangle(next, right, point)
            join(edge, hullEdge[right])
            if (toRight == NONE) fromLeft = edge + 1 else join(edge + 1, toRight)
            toRight = edge + 2
            right = next
            unchecked.add(edge)
        }
        while (sees(point, hullBefore[left])) {
            val next = hullBefore[left]
            val edge = addTriangle(left, next, point)
            join(edge, hullEdge[next])
            if (fromLeft == NONE) toRight = edge + 2 else join(edge + 2, fromLeft)
            fromLeft = edge + 1
            left = next
            unchecked.add(edge)
        }
        link(left, point, fromLeft)
        link(point, right, toRight)
        while (unchecked.isNotEmpty()) check(unchecked.removeLast())
    }

    /** Whether [point] is outside the edge of the hull that starts at [start]. */
    private fun sees(point: Int, start: Int) = orientation(points[start], points[hullNext[start]], points[point]) < 0

    private fun addTriangle(a: Int, b: Int, c: Int): Int {
        starts[end] = a
        starts[end + 1] = b
        starts[end + 2] = c
        end += TRIANGLE_CORNERS
        return end - TRIANGLE_CORNERS
    }

    private fun join(a: Int, b: Int) {
        twins[a] = b
        if (b == NONE) hullEdge[starts[a]] = a else twins[b] = a
    }

    private fun link(from: Int, to: Int, edge: Int) {
        hullNext[from] = to
        hullBefore[to] = from
        hullEdge[from] = edge
    }

    /** Turns [edge] over where the point beyond it is in the circle of its triangle. The newest point is across from it. */
    private fun check(edge: Int) {
        val twin = twins[edge]
        if (twin == NONE) return
        val newest = starts[before(edge)]
        val beyond = starts[before(twin)]
        if (isDelaunay(points[starts[edge]], points[starts[twin]], points[newest], points[beyond])) return
        val outside = twins[before(twin)]
        val inside = twins[before(edge)]
        starts[edge] = beyond
        starts[twin] = newest
        join(edge, outside)
        join(twin, inside)
        join(before(edge), before(twin))
        unchecked.add(edge)
        unchecked.add(next(twin))
    }

    private fun next(edge: Int) = if (edge % TRIANGLE_CORNERS == 2) edge - 2 else edge + 1

    private fun before(edge: Int) = if (edge % TRIANGLE_CORNERS == 0) edge + 2 else edge - 1

    fun forEachEdge(action: (Int, Int) -> Unit) {
        for (edge in 0 until end) if (twins[edge] < edge) action(starts[edge], starts[next(edge)])
    }

    private companion object {
        const val NONE = -1
    }
}
