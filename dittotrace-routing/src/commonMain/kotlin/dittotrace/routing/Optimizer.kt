package dittotrace.routing

import dittotrace.geometry.Box
import dittotrace.geometry.Corner
import dittotrace.geometry.Direction
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.add
import dittotrace.geometry.angleTo
import dittotrace.geometry.cornerTrace
import dittotrace.geometry.first
import dittotrace.geometry.indexOf
import dittotrace.geometry.isArcSegment
import dittotrace.geometry.isInLineWith
import dittotrace.geometry.isOnArc
import dittotrace.geometry.last
import dittotrace.geometry.lineCrossing
import dittotrace.geometry.nearlyOverlaps
import dittotrace.geometry.remove
import dittotrace.geometry.replace
import dittotrace.geometry.reversed
import dittotrace.geometry.simplifyOnce
import dittotrace.geometry.splitAt
import kotlin.math.abs

/** What an [Optimizer] does to a line, as bits of a set. */
object Effort {
    /** Goes the short way where nothing is in between. */
    const val MERGE_SEGMENTS = 1

    /** Leads tracks out of pads in the middle of a side or at a corner. */
    const val SMART_PADS = 1 shl 1

    /** Makes one corner of two wide ones. */
    const val MERGE_OBTUSE = 1 shl 2

    /** Lays short tracks between pads and vias anew. */
    const val FANOUT_CLEANUP = 1 shl 3

    /** Drops corners on straight lines. */
    const val MERGE_IN_LINE = 1 shl 4

    /** Turns by an eighth only. */
    const val ONLY_OBTUSE = 1 shl 5
}

private const val STRAIGHT_COST = 5
private const val OBTUSE_COST = 10
private const val RIGHT_COST = 30
private const val ACUTE_COST = 50
private const val BACK_COST = 60
private const val UNKNOWN_COST = 100

/** What a corner between the two costs: the sharper, the more. */
internal fun cornerCost(before: Segment, after: Segment): Int = when (cornerBetween(before, after)) {
    Corner.STRAIGHT -> STRAIGHT_COST
    Corner.OBTUSE -> OBTUSE_COST
    Corner.RIGHT -> RIGHT_COST
    Corner.ACUTE -> ACUTE_COST
    Corner.BACK -> BACK_COST
    null -> UNKNOWN_COST
}

internal fun cornerCost(path: Polyline): Int = (0 until path.segmentCount - 1).sumOf { cornerCost(path.segment(it), path.segment(it + 1)) }

private fun cornerBetween(before: Segment, after: Segment): Corner? {
    val first = Direction.of(before) ?: return null
    return first.cornerWith(Direction.of(after) ?: return null)
}

private fun isWide(corner: Corner?): Boolean = corner == Corner.STRAIGHT || corner == Corner.OBTUSE

/** Makes lines in [world] shorter and simpler where they stay clear of everything. */
class Optimizer(
    private val world: World,
    private val effort: Int,
    /** What a line has to stay clear of. */
    private val kinds: Int = Kinds.ANY,
    /** Nothing changes out of this. */
    private val area: Box? = null,
    /** The line has to go through this still, if it does. */
    private val keptPoint: Point? = null,
    /** Nothing changes along these. */
    private val keptSides: List<Segment> = emptyList(),
) {
    /** Changes [line], which loses its links. Whether it has got simpler. */
    fun optimize(line: Line): Boolean {
        line.clearLinks()
        val hasArcs = line.path.arcs.isNotEmpty()
        var isChanged = false
        fun run(step: Int, worksWithArcs: Boolean, action: (Line) -> Boolean) {
            if (effort and step != 0 && (worksWithArcs || !hasArcs)) isChanged = action(line) || isChanged
        }
        run(Effort.ONLY_OBTUSE, true, ::widenCorners)
        run(Effort.MERGE_SEGMENTS, false, ::mergeAll)
        run(Effort.MERGE_OBTUSE, false, ::mergeObtuse)
        run(Effort.MERGE_IN_LINE, true, ::mergeInLine)
        run(Effort.SMART_PADS, false, ::leadOutOfPads)
        run(Effort.FANOUT_CLEANUP, false, ::cleanFanout)
        return isChanged
    }

    private fun isHit(line: Line, path: Polyline): Boolean = world.firstObstacle(line.like(path), kinds) != null

    // Going the short way.

    private fun mergeAll(line: Line): Boolean {
        val firstCount = line.path.segmentCount
        var step = firstCount - 1
        line.path = line.path.simplifyOnce()
        if (step < 0) return false
        var path = line.path
        while (true) {
            step = minOf(step, path.segmentCount - 2)
            if (step < 1 || world.isStopped) break
            val shorter = merged(line, path, step)
            if (shorter == null) step-- else path = shorter
        }
        line.path = path
        return path.segmentCount < firstCount
    }

    /** [path] with a simpler way for the first [step] and more of its sides that allow one, or null. */
    private fun merged(line: Line, path: Polyline, step: Int): Polyline? {
        if (line.path.segmentCount < 2) return null
        val firstCost = cornerCost(path)
        return (0 until path.segmentCount - step).firstNotNullOfOrNull { n ->
            if (path.isArcSegment(n) || path.isArcSegment(n + step)) null else shortened(line, path, n, step, firstCost)
        }
    }

    /** [path] with the cheaper way from its side [n] to the one [step] sides on, where that costs less than [firstCost]. */
    private fun shortened(line: Line, path: Polyline, n: Int, step: Int, firstCost: Int): Polyline? {
        val from = path.segment(n).a
        val to = path.segment(n + step).b
        var best: Polyline? = null
        var bestCost = firstCost - 1
        for (startsDiagonal in listOf(false, true)) {
            val bypass = cornerTrace(from, to, startsDiagonal, world.cornerMode)
            val whole = path.copy().also { it.replace(n, n + step, bypass) }.simplifyOnce()
            val cost = cornerCost(whole)
            // Of two that cost the same the second counts.
            if (cost > bestCost || !isAllowed(path, n, n + step + 1, bypass) || isHit(line, bypass)) continue
            best = whole
            bestCost = cost
        }
        return best
    }

    /** Whether the way between the corners [from] and [to] of [path] may become [bypass]. */
    private fun isAllowed(path: Polyline, from: Int, to: Int, bypass: Polyline): Boolean =
        (keptPoint == null || keepsPoint(path, from, to, bypass, keptPoint)) &&
            keptSides.none { side -> (from until to).any { side.nearlyOverlaps(path.segment(it)) } } &&
            (area == null || staysInArea(path, from, to, bypass, area)) &&
            (effort and Effort.ONLY_OBTUSE == 0 || hasWideCorners(path, from, to, bypass))

    private fun keepsPoint(path: Polyline, from: Int, to: Int, bypass: Polyline, p: Point): Boolean =
        (from until to).none { path.segment(it).squaredDistanceTo(p) <= 1 } ||
            (0 until bypass.segmentCount).any { bypass.segment(it).squaredDistanceTo(p) <= 1 }

    private fun staysInArea(path: Polyline, from: Int, to: Int, bypass: Polyline, area: Box): Boolean {
        val startsInside = path[from] in area
        val endsInside = path[to] in area
        return when {
            startsInside && endsInside -> true

            from < path.size - 1 && !startsInside && endsInside && path[from + 1] in area ->
                bypass.segment(0).angleTo(path.segment(from)).isHorizontal

            startsInside && !endsInside && path[to - 1] in area ->
                bypass.segment(bypass.segmentCount - 1).angleTo(path.segment(to - 1)).isHorizontal

            else -> false
        }
    }

    private fun hasWideCorners(path: Polyline, from: Int, to: Int, bypass: Polyline): Boolean {
        val count = bypass.segmentCount
        if (count < 1) return true
        return (0 until count - 1).all { isWide(cornerBetween(bypass.segment(it), bypass.segment(it + 1))) } &&
            (from == 0 || isWide(cornerBetween(path.segment(from - 1), bypass.segment(0)))) &&
            (to >= path.segmentCount || isWide(cornerBetween(bypass.segment(count - 1), path.segment(to))))
    }

    private fun mergeObtuse(line: Line): Boolean {
        val firstCount = line.path.segmentCount
        var step = line.path.size - 3
        if (step < 0) return false
        val path = line.path.copy()
        while (true) {
            step = minOf(step, path.segmentCount - 2)
            if (step < 2 || world.isStopped) break
            if (!mergeObtuse(line, path, step)) step--
        }
        line.path = path
        return path.segmentCount < firstCount
    }

    private fun mergeObtuse(line: Line, path: Polyline, step: Int): Boolean {
        for (n in 0 until path.segmentCount - step) {
            val first = path.segment(n)
            val second = path.segment(n + step)
            val middle = obtuseCrossing(first, second) ?: continue
            if (isHit(line, polylineOf(first.a, middle, second.b))) continue
            path.replace(n + 1, n + step, middle)
            return true
        }
        return false
    }

    /** Where the two would meet at an obtuse corner if both were longer. */
    private fun obtuseCrossing(first: Segment, second: Segment): Point? {
        val crossing = if (cornerBetween(first, second) == Corner.OBTUSE) first.lineCrossing(second) else null
        return crossing?.takeIf { cornerBetween(Segment(first.a, it), Segment(it, second.b)) == Corner.OBTUSE }
    }

    private fun mergeInLine(line: Line): Boolean {
        val path = line.path.copy()
        val firstCount = path.segmentCount
        var i = 0
        while (i < path.segmentCount - 1) {
            val first = path.segment(i)
            val second = path.segment(i + 1)
            val isStraight = !first.isPoint && !second.isPoint && first.isInLineWith(second)
            if (isStraight && !path.isOnArc(i + 1)) path.remove(i + 1)
            i++
        }
        line.path = path
        return path.segmentCount < firstCount
    }

    // Corners of a dragged line.

    /** Takes the sharp corner next to the point that is kept, or to the end, out of [line]. */
    private fun widenCorners(line: Line): Boolean {
        val path = line.path
        val at = if (path.segmentCount == 0) -1 else path.indexOf(keptPoint ?: path.last())
        if (at <= 0 || path.isArcSegment(at - 1) || path.isArcSegment(at)) return false
        val isLast = at >= path.size - 1
        val isStraight = !isLast && cornerBetween(path.segment(at - 1), path.segment(at)) == Corner.STRAIGHT
        return if (isStraight) widenBeside(line, at) else widenCorner(line, if (isLast) at - 1 else at)
    }

    /** Widens the corners before and after the one at [at], which stays where it is. */
    private fun widenBeside(line: Line, at: Int): Boolean {
        val kept = line.path[at]
        val isChanged = widenCorner(line, at - 1)
        val split = line.path.copy().also { it.splitAt(kept) }
        line.path = split
        val next = split.indexOf(kept)
        return (next > 0 && next < split.size - 1 && widenCorner(line, next + 1)) || isChanged
    }

    private fun widenCorner(line: Line, index: Int): Boolean {
        val path = line.path
        val best = (if (isWidenable(path, index)) widerWay(line, index) else null) ?: return false
        line.path = path.copy().also { it.replace(index - 1, index, best) }.simplifyOnce()
        return true
    }

    private fun isWidenable(path: Polyline, index: Int): Boolean {
        if (index <= 0 || index >= path.size - 1) return false
        if (path.isArcSegment(index - 1) || path.isArcSegment(index)) return false
        val corner = cornerBetween(path.segment(index - 1), path.segment(index))
        return corner != null && !isWide(corner) && area?.contains(path[index]) != false
    }

    /** The free way past the corner [index] that stays nearest to it. */
    private fun widerWay(line: Line, index: Int): Polyline? {
        val path = line.path
        val from = path.segment(index - 1).a
        val to = path.segment(index).b
        return listOf(false, true).map { cornerTrace(from, to, it) }
            .filter { it.segmentCount > 0 && !isHit(line, it) }
            .minByOrNull { bypass ->
                val loop = polylineOf(from, path[index], to)
                for (i in bypass.lastIndex downTo 0) loop.add(bypass[i])
                loop.isClosed = true
                abs(loop.area)
            }
    }

    // Ends at pads.

    private fun padOrVia(line: Line, at: Point): RoutedItem? =
        world.joint(at, line.layers.start, line.net)?.links?.find { it.isOf(Kinds.VIA or Kinds.SOLID) }

    private fun leadOutOfPads(line: Line): Boolean {
        if (line.path.size <= 2) return false
        val start = padOrVia(line, line.path.first())
        val end = padOrVia(line, line.path.last())
        val changed = if (start is Solid) leadOut(line, start, isAtEnd = false, mostCorner = MOST_LEAD) else -1
        if (end is Solid) leadOut(line, end, isAtEnd = true, mostCorner = line.path.size - 1 - maxOf(0, changed))
        line.path = line.path.simplifyOnce()
        return true
    }

    private class Lead(val corner: Int, val length: Long, val path: Polyline)

    /** Leads [line] out of [pad] in one of the ways that look good. The corner where the old way goes on, or -1. */
    private fun leadOut(line: Line, pad: Solid, isAtEnd: Boolean, mostCorner: Int): Int {
        if (pad.offset != Point.ZERO) return -1
        val path = if (isAtEnd) line.path.reversed() else line.path
        var best: Lead? = null
        var leastCost = cornerCost(line.path)
        var mostLength = 0L
        for (lead in leadsOut(path, pad, line.width, mostCorner)) {
            val whole = (if (isAtEnd) lead.path.reversed() else lead.path).simplifyOnce()
            val cost = cornerCost(whole)
            val isWorse = cost > leastCost || (cost == leastCost && lead.length <= mostLength)
            if (isWorse || isHit(line, whole)) continue
            best = Lead(lead.corner, lead.length, whole)
            mostLength = maxOf(lead.length, mostLength)
            leastCost = cost
        }
        line.path = (best ?: return -1).path
        return best.corner
    }

    /** The ways out of [pad] that go on along [path] from one of its first corners up to [mostCorner]. */
    private fun leadsOut(path: Polyline, pad: Solid, width: Int, mostCorner: Int): List<Lead> {
        val length = path.length
        val breakouts = breakoutsOf(pad, width).filter { it.length <= length }
        return (1..minOf(mostCorner, MOST_LEAD, path.size - 1))
            .filter { pad.shape(-1)?.collides(Segment(path.first(), path[it]), width / 2) != false }
            .flatMap { corner ->
                breakouts.flatMap { breakout -> listOf(true, false).mapNotNull { leadFrom(breakout, path, corner, it) } }
            }
    }

    private fun leadFrom(breakout: Polyline, path: Polyline, corner: Int, startsDiagonal: Boolean): Lead? {
        val connection = cornerTrace(breakout.last(), path[corner], startsDiagonal)
        if (connection.segmentCount == 0) return null
        if (!isWide(cornerBetween(breakout.segment(breakout.segmentCount - 1), connection.segment(0)))) return null
        val whole = breakout.copy()
        whole.add(connection)
        for (i in corner + 1 until path.size) whole.add(path[i])
        val hasSharp = (0 until whole.segmentCount - 1).any { !isWide(cornerBetween(whole.segment(it), whole.segment(it + 1))) }
        return if (hasSharp) null else Lead(corner, breakout.length, whole)
    }

    /** Lays a line of a few widths between two pads or vias in the simplest way there is. */
    private fun cleanFanout(line: Line): Boolean {
        val path = line.path
        val isShort = path.size > 2 && path.length < line.width * SHORT_WIDTHS
        if (!isShort || !joinsPads(line)) return false
        val simple = listOf(false, true).map { cornerTrace(path.first(), path.last(), it, world.cornerMode) }
            .find { world.firstObstacle(line.like(it)) == null } ?: return false
        line.path = simple
        return true
    }

    private fun joinsPads(line: Line): Boolean =
        padOrVia(line, line.path.first()) != null && (padOrVia(line, line.path.last()) != null || line.via != null)

    private companion object {
        /** How many corners at the end of a line may change for a better way out of a pad. */
        const val MOST_LEAD = 3
        const val SHORT_WIDTHS = 10
    }
}
