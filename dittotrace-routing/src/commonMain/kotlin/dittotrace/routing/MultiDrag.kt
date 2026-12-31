package dittotrace.routing

import dittotrace.geometry.Corner
import dittotrace.geometry.Direction
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.first
import dittotrace.geometry.last
import dittotrace.geometry.lineProjection
import dittotrace.geometry.pointAlong
import dittotrace.geometry.remove
import dittotrace.geometry.resized
import dittotrace.geometry.reversed
import dittotrace.geometry.signedLineDistance
import dittotrace.geometry.slice
import dittotrace.geometry.splitAt
import kotlin.math.sign

/** Drags several tracks next to each other, or both of a pair, so that they stay as far apart as they are. */
class MultiDrag(private val root: World, private val settings: RoutingSettings) : Drag {
    private class Moved(val strand: Strand, var line: Line, val way: Int)

    /** Where the first track went: its side or end before and after, and the way to the tracks next to it. */
    private class Lead(val line: Line, val before: Segment, val across: Point, val direction: Direction?)

    private var strands: List<Strand> = emptyList()
    private lateinit var lead: Strand
    private var dragsEnds = false
    private var from = Point.ZERO
    private var lastGood = Point.ZERO
    private var shove: Shove? = null
    private var last: World? = null
    private var isClear = false

    override var dragged: List<RoutedItem> = emptyList()
        private set
    override val world: World get() = last ?: root
    override val nets: List<Int> get() = strands.map { it.line.net }.distinct()

    override fun start(at: Point, items: List<RoutedItem>): Boolean {
        from = at
        lastGood = at
        strands = root.strandsOf(items, settings.keepsPairsTogether).filter { it.path.segmentCount > 0 }
        if (strands.isEmpty()) return false
        for (strand in strands) strand.takeHold(at, items)
        val end = strands.minBy { it.toEnd }
        val side = strands.minBy { it.toSide }
        dragsEnds = when {
            strands.any { it.isHitAtEnd } -> true
            strands.any { it.isHitAtSide } -> false
            else -> end.toEnd < side.toSide
        }
        lead = strands.firstOrNull { it.isHit } ?: if (dragsEnds) end else side
        if (dragsEnds) dragsEnds = strands.all(::endsLoose)
        if (dragsEnds) {
            for (strand in strands) if (strand.takesLast != true) strand.path = strand.path.reversed()
        }
        if (settings.mode == RouteMode.SHOVE) {
            val base = root.branch()
            for (strand in strands) base.takeOut(strand.line)
            shove = Shove(base, settings)
        }
        return true
    }

    /** Whether nothing goes on from the end of [strand] that would be dragged. */
    private fun endsLoose(strand: Strand): Boolean {
        val end = if (strand.takesLast == true) strand.path.last() else strand.path.first()
        val links = root.joint(end, strand.line)?.links ?: return false
        return links.size == 1 && links[0] is RoutedSegment
    }

    override fun move(to: Point): Boolean {
        val moved = (if (dragsEnds) movedEnds(to) else movedSides(to)).sortedBy { it.way }
        val now = when (settings.mode) {
            RouteMode.WALK_AROUND -> around(moved)
            RouteMode.SHOVE -> shoving(moved)
            RouteMode.MARK_OBSTACLES -> over(moved)
        }
        if (now == null) return false
        last = now
        lastGood = to
        dragged = moved.map { it.line }
        isClear = settings.followsPointer || settings.allowsViolations || !now.hasCollision(dragged)
        return true
    }

    override fun result(isForced: Boolean): World? = if (last != null && (isClear || isForced)) last else null

    private fun line(strand: Strand, path: Polyline = strand.path): Line = strand.line.like(path.copy()).also {
        it.clearLinks()
        it.snapDistance = 0
    }

    private val snap: Int get() = if (settings.smoothsDragged) lead.line.width / 4 else 0

    // Sides.

    private fun movedSides(to: Point): List<Moved> {
        val before = lead.held
        val across = (before.b - before.a).perpendicular
        val guide = Segment(to, to + across.resized(GUIDE))
        val start = guide.lineProjection(from)
        return strands.mapNotNull { strand ->
            val corner = Direction.of(before)?.let { way -> Direction.of(strand.held)?.let(way::cornerWith) }
            if (strand !== lead && corner != Corner.STRAIGHT && corner != Corner.BACK) return@mapNotNull null
            val place = to + across.resized(before.signedLineDistance(strand.held.a))
            val new = line(strand)
            new.snapDistance = snap
            new.dragSegment(if (strand === lead) to else place, strand.side)
            val way = place - start
            Moved(strand, new, way.length * way.dot(across).sign)
        }
    }

    // Ends.

    private fun movedEnds(to: Point): List<Moved> {
        var moved = emptyList<Moved>()
        for (variant in Variant.entries) {
            val lead = leadEnd(to, variant) ?: continue
            moved = movedEnds(to, lead, variant)
            if (moved.all { it.strand === this.lead || it.line.path.lastDirection == lead.direction }) break
        }
        return moved
    }

    /** What is tried until the ends of all tracks run the same way. */
    private enum class Variant { AS_IT_IS, WITHOUT_LAST_SIDE, IN_OLD_DIRECTION }

    private fun start(strand: Strand, variant: Variant): Polyline = strand.path.copy().also {
        if (variant == Variant.WITHOUT_LAST_SIDE && lead.path.size > 2 && it.size > 2) it.remove(it.lastIndex, it.lastIndex)
    }

    private fun leadEnd(to: Point, variant: Variant): Lead? {
        val path = start(lead, variant)
        val before = path.segment(path.segmentCount - 1)
        val new = line(lead, path)
        new.snapDistance = snap
        new.dragCorner(to, new.path.lastIndex)
        if (new.path.segmentCount == 0) return null
        val side = new.path.segment(new.path.segmentCount - 1)
        val isStub = Direction.of(side) != Direction.of(before) && side.length < new.width
        val guide = if (variant == Variant.IN_OLD_DIRECTION || isStub) before else side
        return Lead(new, before, (guide.b - guide.a).perpendicular, Direction.of(guide))
    }

    private fun movedEnds(to: Point, first: Lead, variant: Variant): List<Moved> = strands.mapNotNull { strand ->
        if (strand === lead) return@mapNotNull Moved(strand, first.line, 0)
        val path = start(strand, variant)
        val corner = Direction.of(first.before)?.let { way -> path.lastDirection?.let(way::cornerWith) }
        if (corner != Corner.OBTUSE && corner != Corner.RIGHT && corner != Corner.STRAIGHT) return@mapNotNull null
        val distance = first.before.signedLineDistance(path.last())
        val new = line(strand, path)
        new.dragCorner(to + first.across.resized(distance), new.path.lastIndex, endDirection = first.direction)
        if (new.path.segmentCount == 0) null else Moved(strand, new, 0)
    }

    private val Polyline.lastDirection: Direction? get() = if (segmentCount == 0) null else Direction.of(segment(segmentCount - 1))

    // Around everything.

    private fun around(moved: List<Moved>): World? {
        val base = root.branch()
        for (one in moved) base.takeOut(one.strand.line)
        // Each keeps clear of those before it, so which goes first makes a difference.
        val best =
            listOf(moved, moved.asReversed()).mapNotNull { order -> around(base.branch(), order) }.minByOrNull { it.growth } ?: return null
        for ((one, line) in best.lines) one.line = line
        return best.world
    }

    private class Course(val world: World, val lines: List<Pair<Moved, Line>>, val growth: Long)

    private fun around(world: World, order: List<Moved>): Course? {
        val lines = order.map { one ->
            val walk = world.shortestWay(one.line, settings, MOST_GROWTH, clustersOwnNet = false) ?: return null
            val line = walk.loose()
            world.add(line)
            one to line
        }
        return Course(world, lines, lines.sumOf { (one, line) -> line.path.length - one.line.path.length })
    }

    // Shoving.

    private fun shoving(moved: List<Moved>): World? {
        val shove = checkNotNull(shove)
        shove.clearHeads()
        for (one in moved) shove.add(one.line)
        if (!shove.run()) return null
        val now = shove.current.branch()
        for (strand in strands) if (moved.none { it.strand === strand }) now.add(strand.line.loose())
        for ((i, one) in moved.withIndex()) {
            one.line = ((if (shove.isChanged(i)) shove.line(i) else null) ?: one.line).loose()
            now.add(one.line)
        }
        return now
    }

    // Over everything.

    private fun over(moved: List<Moved>): World {
        val now = root.branch()
        for ((i, one) in moved.withIndex()) {
            for (j in i + 1 until moved.size) now.clipped(moved[j].line, one.line)?.let { moved[j].line = it }
        }
        for (one in moved) {
            now.takeOut(one.strand.line)
            one.line = one.line.loose()
            now.add(one.line)
        }
        return now
    }

    /** [line] cut off where it comes too close to [other], or null where it does not. */
    private fun World.clipped(line: Line, other: Line): Line? {
        val search = ObstacleSearch.ALL
        fun collides(it: Line) = isInWay(other, it, it.layers.start, search, null)
        if (!collides(line)) return null
        var best: Polyline? = null
        var length = line.path.length.toInt()
        var step = length / 2 - 1
        while (step > SHORTEST_CLIP) {
            val path = line.path.copy()
            val index = path.splitAt(path.pointAlong(length))
            val part = path.slice(0, index)
            if (collides(line.like(part))) {
                length -= step
            } else {
                best = part
                length += step
            }
            step /= 2
        }
        return line.like(best ?: Polyline(listOf(line.path.first())))
    }

    private companion object {
        const val MOST_GROWTH = 3.0
        const val GUIDE = 10_000_000
        const val SHORTEST_CLIP = 100
    }
}
