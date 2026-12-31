package dittotrace.routing

import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.lengthTo
import dittotrace.geometry.nearestPoint
import dittotrace.geometry.nearlyOverlaps
import dittotrace.geometry.pointAlong
import dittotrace.geometry.simplifyOnce
import dittotrace.geometry.splitAt
import dittotrace.geometry.squaredDistanceTo
import kotlin.math.max

/**
 * Moves the tracks of [others] away from a track until they are [RoutingSettings.spreadDistance] from the part of it that is
 * between where it is started and where the pointer is, and from each other.
 */
class TrackSpreader(private val board: World, private val settings: RoutingSettings, private val others: List<LinkedItem>) : Placement {
    /** One of the tracks that move: all of it, and the part between [from] and [to] that can. */
    private class Lane(val whole: Line, val from: Point, val to: Point) {
        lateinit var part: Line
    }

    private var lanes: List<Lane> = emptyList()
    private var root = Line(Polyline(), 0, LayerRange.of(0), NoNet.NEVER)
    private val base = board.branch()
    private var spread: World? = null

    override var start = Point.ZERO
        private set
    override var end = Point.ZERO
        private set
    override val layer: Int get() = root.layers.start
    override val world: World get() = spread ?: base
    override val nets: List<Int> get() = lanes.map { it.whole.net }.distinct()
    override val traces: List<Line> get() = emptyList()
    override val hasFixed: Boolean get() = spread != null
    override fun result(): World? = spread

    override fun start(at: Point, item: RoutedItem?): Boolean {
        val piece = item as? LinkedItem
        if (piece == null || !piece.isOf(Kinds.TRACK)) return false
        start = at
        end = at
        root = board.lineOf(piece)
        val lines = ArrayList<Line>()
        for (other in others) {
            if (other.isOf(Kinds.TRACK) && !root.isLinkedTo(other) && lines.none { it.isLinkedTo(other) }) lines += board.lineOf(other)
        }
        val margin = root.width + lines.sumOf { it.width }
        lanes = lines.sortedBy { it.path.nearestPoint(at).squaredDistanceTo(at) }.map { lane(it, margin) }
        for (lane in lanes) lane.part = base.cut(lane.whole, lane.from, lane.to) ?: return false
        return lanes.isNotEmpty()
    }

    /** The part of [line] that the chosen pieces are in, and [margin] more on both sides. */
    private fun lane(line: Line, margin: Int): Lane {
        val path = line.path
        val places = others.filter(line::isLinkedTo).flatMap { listOf(it.anchor(0), it.anchor(1)) }
            .map { path.lengthTo(path.nearestPoint(it, allowInsideArcs = false)) }.filter { it >= 0 }
        val first = max(0, (places.minOrNull() ?: 0) - margin)
        val last = minOf(path.length, (places.maxOrNull() ?: 0).toLong() + margin).toInt()
        return Lane(line, path.pointAlong(first), path.pointAlong(last))
    }

    /** Cuts [line] at both places, and gives the part between them. */
    private fun World.cut(line: Line, from: Point, to: Point): Line? {
        takeOut(line)
        val path = line.path.copy()
        path.splitAt(from)
        path.splitAt(to)
        val whole = line.like(path)
        add(whole)
        val first = joint(from, whole) ?: return null
        val last = joint(to, whole) ?: return null
        return linesBetween(first, last).firstOrNull()
    }

    override fun move(to: Point, end: RoutedItem?): Boolean {
        val world = base.branch()
        val nearest = root.path.nearestPoint(to)
        val head = if (nearest == start) null else world.cut(root, start, nearest)
        spread = head?.let { spreadBeside(world, it) } ?: return false
        this.end = nearest
        return true
    }

    private fun spreadBeside(world: World, head: Line): World? {
        for (lane in lanes) world.takeOut(lane.part)
        return moveAway(world, head)?.let { settle(world, head, it) }
    }

    /** Leads each track around those before it with the distance they are to have, the nearest first. Null where one can not. */
    private fun moveAway(world: World, head: Line): List<Line>? {
        val placed = HashSet<RoutedItem>(head.links)
        val spacious = HashSet<RoutedItem>(head.links)
        val clearance = { a: RoutedItem, b: RoutedItem ->
            when {
                a !in placed && b !in placed -> 0
                a.net == b.net || (a !in spacious && b !in spacious) -> BY_RULES
                else -> settings.spreadDistance
            }
        }
        val lines = lanes.map { lane ->
            val line = around(world, lane.part, clearance) ?: return null
            world.add(line)
            placed += line.links
            line.links.filterNotTo(spacious) { it is RoutedSegment && lane.part.runsAlong(it.segment) }
            line
        }
        return lines.map { line ->
            world.takeOut(line)
            line.loose().also { it.path = it.path.simplifyOnce(keepInLine = false) }
        }
    }

    /** Whether [side] lies on this line for more than a trace. */
    private fun Line.runsAlong(side: Segment): Boolean = (0 until path.segmentCount).any { i ->
        val own = path.segment(i)
        own.nearlyOverlaps(side) && (own.commonWith(side)?.first?.length ?: 0) > LEAST_OVERLAP
    }

    /** Leads the lines around everything with the usual distances, the farthest first, and makes them simpler. Null where one can not be. */
    private fun settle(world: World, head: Line, away: List<Line>): World? {
        var area: Box? = null
        val settled = lanes.indices.reversed().map { i ->
            val line = around(world, away[i], null) ?: return null
            line.changedArea(lanes[i].part)?.let { area = area?.merged(it) ?: it }
            line.path = line.path.simplifyOnce(keepInLine = false)
            world.add(line)
            line to sidesAlong(head, away[i])
        }
        val changed = area?.inflated(AREA_MARGIN * root.width)
        for ((line, kept) in settled) {
            world.takeOut(line)
            val simple = line.loose()
            val effort = Effort.MERGE_SEGMENTS or Effort.MERGE_IN_LINE or Effort.ONLY_OBTUSE
            Optimizer(world, effort, area = changed, keptSides = kept).optimize(simple)
            world.add(simple)
        }
        return world
    }

    private fun sidesAlong(head: Line, line: Line): List<Segment> = (0 until line.segmentCount).map(line.path::segment)
        .filter { side -> (0 until head.segmentCount).any { head.path.segment(it).commonWith(side) != null } }

    private fun around(world: World, line: Line, clearance: ((RoutedItem, RoutedItem) -> Int)?): Line? {
        val walkaround = Walkaround(world, settings.walkaroundSteps)
        walkaround.clearance = clearance
        walkaround.usesClusters = false
        walkaround.mostGrowth = null
        val walks = walkaround.route(line, listOf(Walkaround.Way.CLOCKWISE, Walkaround.Way.COUNTER_CLOCKWISE), stopsAtFirst = true)
        return walks.values.firstOrNull { it.state == Walkaround.State.DONE }?.line?.loose()
    }

    override fun fix(at: Point, end: RoutedItem?, isLast: Boolean): Boolean = spread != null

    private companion object {
        /** Leaves a distance to the rules. */
        const val BY_RULES = -1
        const val LEAST_OVERLAP = 100

        /** How far around what changed tracks are made simpler, in widths of the track that the others move away from. */
        const val AREA_MARGIN = 4
    }
}
