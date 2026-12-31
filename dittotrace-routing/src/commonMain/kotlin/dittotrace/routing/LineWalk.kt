package dittotrace.routing

import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.add
import dittotrace.geometry.first
import dittotrace.geometry.indexOf
import dittotrace.geometry.isOnEdge
import dittotrace.geometry.last
import dittotrace.geometry.reversed
import dittotrace.geometry.selfCrossing
import dittotrace.geometry.simplifyOnce
import dittotrace.geometry.slice
import dittotrace.geometry.splitAt
import dittotrace.geometry.squaredDistanceTo
import dittotrace.geometry.toList

private enum class Place { INSIDE, OUTSIDE, ON_EDGE }

/** A corner of the line, of the hull, or of both. */
private class Corner(val at: Point, val place: Place, val onPath: Int, var onHull: Int = -1) {
    val next = ArrayList<Corner>(3)
    var isVisited = false
    val isHull: Boolean get() = onHull >= 0
}

/**
 * This path led around [hull] instead of through it, to its left or, where [clockwise], to its right. Null where it starts
 * inside or cannot get out again.
 */
fun Polyline.walkedAround(hull: Polyline, clockwise: Boolean): Polyline? {
    if (segmentCount < 1) return null
    if (hull.contains(first()) && !hull.isOnEdge(first())) return null
    val path = copy()
    val around = hull.copy()
    val corners = cornersOf(path, around, hullCrossings(hull, this).map { it.at }, clockwise)
    return Walk(path, hull, around.size, corners).run()
}

/** The corners of the path, then those of the hull that are not on it, all joined to the ones next to them. */
private fun cornersOf(path: Polyline, hull: Polyline, crossings: List<Point>, clockwise: Boolean): List<Corner> {
    splitWhereTheyMeet(path, hull, crossings)
    val around = if (clockwise) hull else hull.reversed()
    val corners = ArrayList<Corner>(path.size + around.size)
    val byPlace = HashMap<Point, Corner>()
    for (i in path.indices) {
        val p = path[i]
        corners += Corner(p, placeOf(p, around), i).also { if (p !in byPlace) byPlace[p] = it }
    }
    for (i in 0 until path.size) {
        if (i + 1 < path.size) corners[i].next += corners[i + 1]
        if (i > 0) corners[i].next += corners[i - 1]
    }
    for (i in around.indices) {
        val known = byPlace[around[i]]
        if (known != null) {
            known.onHull = i
        } else {
            val corner = Corner(around[i], Place.ON_EDGE, -1, i)
            corners += corner
            byPlace[corner.at] = corner
        }
    }
    for (i in around.indices) byPlace.getValue(around[i]).next += byPlace.getValue(around[(i + 1) % around.size])
    return corners
}

/** Gives [path] and [hull] a corner wherever they cross or touch. */
private fun splitWhereTheyMeet(path: Polyline, hull: Polyline, crossings: List<Point>) {
    path.selfCrossing()?.at?.let { if (it != path.last()) path.splitAt(it) }
    for (at in crossings) {
        if (path.indexOf(at, 1) < 0) path.splitAt(at)
        if (hull.indexOf(at, 1) < 0) hull.splitAt(at)
    }
    for (p in path.points.toList()) if (hull.isOnEdge(p) && hull.indexOf(p) < 0) hull.splitAt(p)
}

private fun placeOf(p: Point, hull: Polyline): Place = when {
    hull.isOnEdge(p) -> Place.ON_EDGE
    hull.contains(p) -> Place.INSIDE
    else -> Place.OUTSIDE
}

private class Walk(private val path: Polyline, private val hull: Polyline, private val hullSize: Int, private val corners: List<Corner>) {
    private val end = path.last()
    private val endsInside = hull.contains(end) && !hull.isOnEdge(end)
    private val out = Polyline()
    private var least = Long.MAX_VALUE

    fun run(): Polyline? {
        var corner = corners[0]
        var before: Corner? = null
        var isStopped = false
        var steps = 1
        while (corner.onPath != path.lastIndex && !isStopped && !corner.isVisited) {
            if (++steps > MOST_STEPS) return null
            out.add(corner.at)
            val next = when (corner.place) {
                Place.OUTSIDE -> alongPath(corner, before)
                Place.ON_EDGE -> out(corner) ?: alongBoth(corner) ?: alongHull(corner)?.also { isStopped = isPastEnd(corner, it) }
                Place.INSIDE -> null
            } ?: return null
            if (isStopped) break
            corner.isVisited = true
            before = corner
            corner = next
        }
        if (!isStopped) out.add(corner.at)
        return out.simplifyOnce(keepInLine = true).withArcsOf(path)
    }

    private fun areNeighbours(a: Int, b: Int) = (a > 0 && a - 1 == b) || (a < path.size - 1 && a + 1 == b)

    private fun isAhead(corner: Corner, next: Corner) = next.onHull == (corner.onHull + 1) % hullSize

    private fun alongPath(corner: Corner, before: Corner?): Corner? {
        val ways = corner.next.filter { areNeighbours(it.onPath, corner.onPath) && it.place != Place.INSIDE }
        return ways.find { !it.isVisited } ?: ways.lastOrNull { it !== before }
    }

    private fun out(corner: Corner) = corner.next.find { it.place == Place.OUTSIDE && !it.isVisited }

    private fun alongBoth(corner: Corner) =
        corner.next.find { it.place == Place.ON_EDGE && !it.isHull && areNeighbours(it.onPath, corner.onPath) && isAhead(corner, it) }

    private fun alongHull(corner: Corner): Corner? {
        val next = corner.next.find { it.place == Place.ON_EDGE && isAhead(corner, it) } ?: return null
        for (other in corners) if (other.isHull) other.isVisited = false
        return next
    }

    /** Whether the way along the hull leads away again from an end inside it. The path then ends at the point closest to that. */
    private fun isPastEnd(corner: Corner, next: Corner): Boolean {
        if (!endsInside) return false
        val squared = next.at.squaredDistanceTo(end)
        if (squared < least) {
            least = squared
            return false
        }
        out.add(Segment(corner.at, next.at).nearestPoint(end))
        return true
    }

    private companion object {
        const val MOST_STEPS = 1000
    }
}

/** This path with the arcs that [original] has where the two start and end alike. */
private fun Polyline.withArcsOf(original: Polyline): Polyline {
    if (original.arcs.isEmpty()) return this
    val most = minOf(size, original.size)
    var head = 0
    while (head < most && this[head] == original[head]) head++
    var tail = 0
    while (tail < most - head && this[lastIndex - tail] == original[original.lastIndex - tail]) tail++
    if (head == 0 && tail == 0) return this
    val rebuilt = if (head > 0) original.slice(0, head - 1) else Polyline()
    if (head + tail < size) rebuilt.add(slice(maxOf(head - 1, 0), size - tail - 1))
    if (tail > 0) rebuilt.add(original.slice(original.size - tail, original.lastIndex))
    return rebuilt
}
