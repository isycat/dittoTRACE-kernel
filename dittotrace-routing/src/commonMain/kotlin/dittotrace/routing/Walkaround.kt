package dittotrace.routing

import dittotrace.geometry.Polyline
import dittotrace.geometry.first
import dittotrace.geometry.isNotEmpty
import dittotrace.geometry.last
import dittotrace.geometry.simplifyOnce

/** Leads lines around what is in their way. */
class Walkaround(private val world: World, private val mostSteps: Int) {
    enum class Way { CLOCKWISE, COUNTER_CLOCKWISE, SHORTEST }

    enum class State {
        DONE,

        /** The line is not free of all things, or does not get to its end. */
        ALMOST_DONE,
        STUCK,
    }

    class Walk(val state: State, val line: Line)

    var kinds: Int = Kinds.ANY

    /** Whether the first, which is in the world, is something to go around for the second. */
    var filter: ((RoutedItem, RoutedItem) -> Boolean)? = null
    var clearance: ((RoutedItem, RoutedItem) -> Int)? = null

    /** The only things to go around, where that is not null. */
    var onlyAround: Set<RoutedItem>? = null

    /** Whether things that stand too close to pass between are gone around together. */
    var usesClusters: Boolean = true

    /** Whether things of one net are gone around together too. */
    var clustersOwnNet: Boolean = false

    /** Gives a way up when it gets this many times as long as the line was; null never does. */
    var mostGrowth: Double? = MOST_GROWTH

    private var seen = HashSet<RoutedItem>()
    private var crowded = HashSet<CrowdKey>()

    private class Course(val way: Way, var line: Line) {
        var state: State? = null
    }

    /** Leads [line] around in each of [ways]. With [stopsAtFirst] the first way that is free ends the search. */
    fun route(line: Line, ways: List<Way>, stopsAtFirst: Boolean = false): Map<Way, Walk> =
        world.watched(MoveWatch.WALK_SHARE) { tell -> route(line, ways, stopsAtFirst, tell) }

    private fun route(line: Line, ways: List<Way>, stopsAtFirst: Boolean, tell: (Double) -> Unit): Map<Way, Walk> {
        val courses = ways.sorted().map { way -> Course(way, line.copy().also { it.clearLinks() }) }
        val firstLength = line.path.length
        seen = HashSet()
        crowded = HashSet()
        var steps = 0
        while (steps++ < mostSteps && !world.isStopped) {
            tell(steps.toDouble() / mostSteps)
            step(courses)
            if (stopsAtFirst && firstDone(courses, firstLength)) break
            for (course in courses) limit(course, firstLength)
            if (courses.none { it.state == null }) break
        }
        return courses.associate { it.way to finished(it, line) }
    }

    /** Whether one is done. Those before it are given up when they are too long. */
    private fun firstDone(courses: List<Course>, firstLength: Long): Boolean {
        for (course in courses) {
            if (course.state == State.DONE) return true
            limit(course, firstLength)
        }
        return false
    }

    private fun limit(course: Course, firstLength: Long) {
        val most = mostGrowth ?: return
        if (course.state != State.DONE && course.line.path.length.toDouble() / firstLength.toDouble() > most) {
            course.state = State.ALMOST_DONE
        }
    }

    private fun finished(course: Course, line: Line): Walk {
        var state = course.state ?: State.ALMOST_DONE
        val path = course.line.path
        if (path.segmentCount < 1 || path.first() != line.path.first()) state = State.STUCK
        if (path.isNotEmpty() && path.last() != line.path.last()) state = State.ALMOST_DONE
        return Walk(state, course.line)
    }

    private fun step(courses: List<Course>) {
        val clusters = courses.map { course ->
            if (course.state != null) return@map emptyList()
            val obstacle = nearestObstacle(course.line)
            if (obstacle == null) {
                course.state = State.DONE
                emptyList()
            } else {
                clusterOf(obstacle, course.line)
            }
        }
        for ((course, cluster) in courses.zip(clusters)) {
            if (cluster.isEmpty()) continue
            val next = when (course.way) {
                Way.CLOCKWISE -> around(cluster, course.line, true)
                Way.COUNTER_CLOCKWISE -> around(cluster, course.line, false)
                Way.SHORTEST -> shortest(cluster, course.line)
            }
            if (next == null) course.state = State.STUCK else course.line = next
        }
    }

    private fun nearestObstacle(line: Line): Obstacle? {
        val only = onlyAround
        val search = ObstacleSearch(
            kinds,
            hullTolerance = HULL_SLACK,
            isLenient = false,
            filter = if (only != null) { item, _ -> item in only } else filter,
            clearance = if (only != null) null else clearance,
        )
        return world.nearestObstacle(line, search)
    }

    private fun clusterOf(obstacle: Obstacle, line: Line): List<RoutedItem> {
        if (!usesClusters) return listOf(obstacle.item)
        val layer = line.layers.start
        val margin = 2 * obstacle.clearance + line.width
        val key = CrowdKey(obstacle.item, layer, line.net, margin)
        if (key !in world.crowds && key !in crowded) {
            val cluster = world.clusterAround(obstacle.item, layer, null, line.net, margin, MOST_IN_CLUSTER, clustersOwnNet)
            if (!cluster.isCut) return cluster.items
            val isOfRoot = cluster.items.all { it.owningWorld?.isRoot == true }
            (if (isOfRoot) world.crowds else crowded) += key
        }
        return world.clusterAround(obstacle.item, layer, null, line.net, null, overridesExempt = clustersOwnNet).items
    }

    /** [line] led around each of [cluster], or null where it cannot be. */
    private fun around(cluster: List<RoutedItem>, line: Line, clockwise: Boolean): Line? {
        val search = ObstacleSearch(isLenient = false, clearance = clearance)
        val layer = line.layers.start
        var path = line.path
        for (item in cluster) {
            val needed = world.clearance(item, line, search)
            val hull = world.hullFor(item, needed, line.width, layer)
            path = path.simplifyOnce().walkedAround(hull, clockwise) ?: return null
        }
        return line.copy().also { it.path = path }
    }

    private fun shortest(cluster: List<RoutedItem>, line: Line): Line? {
        val search = ObstacleSearch(filter = filter, clearance = clearance)
        val first = around(cluster, line, true)
        val second = around(cluster, line, false)
        val ways = if (first != null && second != null) {
            val isFirstHit = world.firstObstacle(first, search) != null
            val isSecondHit = world.firstObstacle(second, search) != null
            when {
                isFirstHit != isSecondHit -> listOf(if (isFirstHit) second else first)
                first.path.length > second.path.length -> listOf(second, first)
                else -> listOf(first, second)
            }
        } else {
            listOfNotNull(second ?: first)
        }
        val layer = line.layers.start
        val isBack = ways.isNotEmpty() && seen.any { world.isInWay(ways[0], it, layer, search, null) }
        seen += cluster
        return ways.getOrNull(if (isBack) 1 else 0)
    }

    companion object {
        /** How much closer to exact hulls a line may be, for they are rounded. */
        internal const val HULL_SLACK = 5
        private const val MOST_GROWTH = 10.0
        private const val MOST_IN_CLUSTER = 2048
    }
}

/** A cluster that came out too large to be gone around as one. */
internal data class CrowdKey(val item: RoutedItem, val layer: Int, val net: Int, val margin: Int)

/** The outline that the middle of a track of [width] keeps to around [item], a box where tracks have square corners. */
internal fun World.hullFor(item: RoutedItem, clearance: Int, width: Int, layer: Int): Polyline {
    val half = if (item is RoutedSegment || item is RoutedVia || item is Hole) width / 2 else (width + 1) / 2
    val hull = hull(item, clearance + half, layer)
    return if (cornerMode.isSquare) boxHull(hull) else hull
}
