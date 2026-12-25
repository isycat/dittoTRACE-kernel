package dittotrace.routing

import dittotrace.geometry.Arc
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
import dittotrace.geometry.first
import dittotrace.geometry.insert
import dittotrace.geometry.isArcSegment
import dittotrace.geometry.last
import dittotrace.geometry.looksLike
import dittotrace.geometry.nearestPoint
import dittotrace.geometry.reversed
import dittotrace.geometry.selfCrossing
import dittotrace.geometry.simplifyOnce

/** Moves single lines of [world] out of the way of others. */
class LineShover(private val world: World, private val override: ((RoutedItem, RoutedItem) -> Int)? = null) {
    /** How far apart [a] and [b] have to be, with the holes of both. */
    fun clearance(a: RoutedItem, b: RoutedItem): Int {
        val fixed = override?.invoke(a, b) ?: -1
        if (fixed >= 0) return fixed
        var needed = world.rules.clearance(a, b, isLenient = false)
        a.hole?.let { needed = maxOf(needed, world.rules.clearance(it, b, isLenient = false)) }
        b.hole?.let { needed = maxOf(needed, world.rules.clearance(a, it, isLenient = false)) }
        return needed
    }

    /**
     * [obstacle] on a path that keeps clear of [current] and has the same ends, or null where there is none. It goes to the
     * side of [current] where the start of that is not, or its end with [isReversed].
     */
    fun aside(current: Line, obstacle: Line, isReversed: Boolean = false): Line? {
        val bare = obstacle.copy().also {
            it.clearLinks()
            it.removeVia()
        }
        val via = current.via
        val path = if (via != null && (!current.layers.overlaps(obstacle.layers) || current.segmentCount == 0)) {
            asideOfVia(current, via, bare, isReversed)
        } else {
            asideOfLine(current, bare, isReversed)
        } ?: return null
        bare.path = path
        obstacle.via?.let(bare::appendVia)
        return bare
    }

    private fun viaHull(via: RoutedVia, line: Line): Polyline {
        val layer = line.layers.start
        val hole = via.hole
        val byHole = if (hole == null) 0 else clearance(hole, line) + via.drill / 2 - via.diameter(layer) / 2
        return world.hull(via, maxOf(clearance(via, line), byHole) + line.width / 2, layer)
    }

    private fun asideOfVia(current: Line, via: RoutedVia, obstacle: Line, isReversed: Boolean): Polyline? {
        val hull = viaHull(via, obstacle)
        val clockwise = obstacle.path.walkedAround(hull, true) ?: return null
        val other = obstacle.path.walkedAround(hull, false) ?: return null
        val path = if (isRightSide(current, obstacle, clockwise, isReversed)) clockwise else other
        val keepsEnds = path.size >= 2 && path.first() == obstacle.path.first() && path.last() == obstacle.path.last()
        return if (!keepsEnds || isHit(obstacle.like(path), current)) null else path
    }

    private fun asideOfLine(current: Line, obstacle: Line, isReversed: Boolean): Polyline? {
        val layer = obstacle.layers.start
        val clearance = clearance(current, obstacle)
        val (hasViaAtStart, hasViaAtEnd) = if (obstacle.path.size < 2) {
            false to false
        } else {
            hasVia(obstacle.path.first(), obstacle) to hasVia(obstacle.path.last(), obstacle)
        }
        for (attempt in 0 until EXPANSIONS) {
            val extra = attempt * EXPANSION
            val hulls = ArrayList<Polyline>()
            for (i in 0 until current.segmentCount) {
                val forArc = if (current.path.isArcSegment(i)) Arc.FINE_ERROR else 0
                val piece = RoutedSegment.of(current, current.path.segment(i))
                hulls += piece.hull(clearance + forArc + extra + obstacle.width / 2, layer)
            }
            current.via?.let { hulls += viaHull(it, obstacle) }
            val isLast = attempt == EXPANSIONS - 1
            val movable = if (isLast) MovableEnds(!hasViaAtStart, !hasViaAtEnd) else MovableEnds(start = false, end = false)
            val path = around(hulls, current, obstacle, movable, isReversed)
            if (path != null) return path
        }
        return null
    }

    private fun hasVia(at: Point, line: Line): Boolean = world.joint(at, line)?.via != null

    /** Which ends of a line may move onto the hulls. */
    private class MovableEnds(val start: Boolean, val end: Boolean)

    private fun around(hulls: List<Polyline>, current: Line, obstacle: Line, movable: MovableEnds, isReversed: Boolean): Polyline? {
        for ((ordered, clockwise) in listOf(hulls to false, hulls to true, hulls.asReversed() to false, hulls.asReversed() to true)) {
            val from = obstacle.path.copy()
            if ((movable.start || movable.end) && obstacle.segmentCount >= 1) {
                val start = placeOnHull(ordered, obstacle.path.first())
                val end = placeOnHull(ordered, obstacle.path.last())
                if (movable.end && end != null) from.add(end)
                if (movable.start && start != null) from.insert(0, start)
            }
            var path: Polyline? = from
            for (hull in ordered) path = path?.walkedAround(hull, clockwise)?.simplifyOnce()
            if (path != null && isUsable(path, from, current, obstacle, isReversed)) return path
        }
        return null
    }

    private fun isUsable(path: Polyline, from: Polyline, current: Line, obstacle: Line, isReversed: Boolean): Boolean {
        if (path.isEmpty() || path.last() != from.last() || path.first() != from.first()) return false
        if (!differs(path, from) && !path.looksLike(from)) return false
        return isRightSide(current, obstacle, path, isReversed) && path.selfCrossing() == null && !isHit(obstacle.like(path), current)
    }

    /** Whether a corner is another one, counted from the start and from the end. */
    private fun differs(path: Polyline, from: Polyline): Boolean {
        val shared = minOf(path.size, from.size)
        return (0 until shared).any { path[it] != from[it] } &&
            (1..shared).any { path[path.size - it] != from[from.size - it] }
    }

    /** The place on the first of [hulls] that [p] is inside of or nearly on, or on the one that is nearest. */
    private fun placeOnHull(hulls: List<Polyline>, p: Point): Point? {
        var least = END_REACH
        var found: Point? = null
        for (hull in hulls) {
            val place = hull.nearestPoint(p)
            val distance = if (hull.contains(p)) 0 else (place - p).length
            if (distance < least) {
                least = distance
                found = place
            }
        }
        return found
    }

    /** Whether [shoved] leaves the start of [current] on the side of [obstacle] where it was. */
    private fun isRightSide(current: Line, obstacle: Line, shoved: Polyline, isReversed: Boolean): Boolean {
        val start = when {
            current.path.isEmpty() -> current.via?.at ?: return true
            isReversed -> current.path.last()
            else -> current.path.first()
        }
        val test = InsideTest(start)
        test.add(obstacle.path)
        test.add(shoved.reversed())
        return !test.isInside()
    }

    private fun isHit(line: Line, current: Line): Boolean = world.isInWay(line, current, line.layers.start, ObstacleSearch.ALL, null)

    private companion object {
        const val EXPANSIONS = 3
        const val EXPANSION = 1000
        const val END_REACH = 1000
    }
}
