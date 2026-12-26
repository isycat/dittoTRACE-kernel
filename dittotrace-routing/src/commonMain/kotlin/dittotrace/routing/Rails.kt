package dittotrace.routing

import dittotrace.geometry.Direction
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.add
import dittotrace.geometry.first
import dittotrace.geometry.last
import kotlin.math.abs
import kotlin.math.sqrt

private val DIAGONAL = sqrt(2.0)

/** How long one step this way is. */
internal val Direction.stride: Double get() = if (isDiagonal) DIAGONAL else 1.0

private val Direction.across: Point get() = turned(2).step

/** How far on [p] is this way, in steps times [stride] squared. */
internal fun Direction.ahead(p: Point): Long = p.dot(step)

/** How far to the right of this way [p] is, in the same measure. */
internal fun Direction.side(p: Point): Long = p.dot(across)

/** An endless line in one of the eight directions. Where two of them meet is told without rounding, but where they are both diagonal. */
internal data class Rail(val way: Direction, val side: Long) {
    /** The rail that is [distance] to the right of this one. */
    fun beside(distance: Double): Rail = Rail(way, side + (distance * way.stride).toRounded())

    /** Where this meets [other]; null where the two are parallel. */
    fun meet(other: Rail): Point? = meet(way.across, side, other.way.across, other.side)

    /** The place on this that is as far on as [ahead], or one step further. */
    fun at(ahead: Long): Point {
        val even = if (way.isDiagonal && (ahead + side) % 2 != 0L) ahead + 1 else ahead
        return checkNotNull(meet(way.across, side, way.step, even))
    }

    /** Where this crosses the line on which all points are as far on this [way] as [ahead]. */
    fun cross(way: Direction, ahead: Long): Point? = meet(this.way.across, side, way.step, ahead)
}

/** The rail that goes this way through [p]. */
internal fun Direction.railThrough(p: Point): Rail = Rail(this, side(p))

internal fun Double.toRounded(): Long = kotlin.math.round(this).toLong()

/** The point whose products with [a] and [b] are [first] and [second]. */
private fun meet(a: Point, first: Long, b: Point, second: Long): Point? {
    val determinant = a.cross(b)
    if (determinant == 0L) return null
    val x = first * b.y - second * a.y
    val y = second * a.x - first * b.x
    return Point.clamped((x / determinant.toDouble()).toRounded(), (y / determinant.toDouble()).toRounded())
}

/** The direction of [side] where it goes one of the eight ways exactly. */
private fun exactWay(side: Segment): Direction? {
    val by = side.b - side.a
    val isExact = by.x == 0 || by.y == 0 || abs(by.x.toLong()) == abs(by.y.toLong())
    return if (isExact) Direction.of(by) else null
}

/** A line [distance] to the right of [side]. */
private class Beside(val side: Segment, distance: Double) {
    val rail: Rail? = exactWay(side)?.let { it.railThrough(side.a).beside(distance) }
    private val dx = side.b.x.toDouble() - side.a.x
    private val dy = side.b.y.toDouble() - side.a.y
    private val length = sqrt(dx * dx + dy * dy)
    private val x = side.a.x - dy / length * distance
    private val y = side.a.y + dx / length * distance

    fun meet(next: Beside): Point? {
        val ours = rail
        val theirs = next.rail
        if (ours != null && theirs != null) return ours.meet(theirs)
        val determinant = dx * next.dy - dy * next.dx
        if (abs(determinant) < LEAST_SINE * length * next.length) return null
        val t = ((next.x - x) * next.dy - (next.y - y) * next.dx) / determinant
        return Point.clamped((x + t * dx).toRounded(), (y + t * dy).toRounded())
    }

    /** The point beside the end of the side. */
    fun end(): Point = rail?.let { it.at(it.way.ahead(side.b)) } ?: Point.clamped((x + dx).toRounded(), (y + dy).toRounded())

    private companion object {
        const val LEAST_SINE = 1e-6
    }
}

/**
 * The corners and the end of a track that goes [distance] to the right of [trunk], after it has come beside its first side. Sides that are
 * too short for the track to follow are left out. Null where that is so for the first.
 */
internal fun besideTrunk(trunk: Polyline, distance: Double): List<Point>? {
    val sides = (0 until trunk.segmentCount).mapTo(ArrayList()) { Beside(trunk.segment(it), distance) }
    while (sides.isNotEmpty()) {
        val corners = cornersOf(sides) ?: return null
        // The first side starts somewhere on its line: only that it still goes on is asked.
        val bad = sides.indices.firstOrNull { i ->
            val by = if (i == 0) corners[0] - sides[0].side.a else corners[i] - corners[i - 1]
            by.dot(sides[i].side.b - sides[i].side.a) < 0
        } ?: return corners
        if (bad == 0) break
        sides.removeAt(bad)
    }
    return null
}

private fun cornersOf(sides: List<Beside>): List<Point>? = sides.zipWithNext { a, b -> a.meet(b) ?: return null } + sides.last().end()

/** What a [Fan] is made for: tracks in the order in which they lie from left to right for one who looks along [way]. */
internal class FanPlan(
    val way: Direction,
    /** Where the tracks start, how far each goes straight on at least, and how far to the right of the middle its lane is. */
    val starts: List<Point>,
    val exits: List<Int>,
    val lanes: List<Double>,
    /** How far the middle of each track has to be from that of the next. */
    val pitches: List<Double>,
)

/** Leads tracks from where they start into lanes beside each other: straight on, over by a diagonal, and straight on again. */
internal class Fan(private val plan: FanPlan, val middle: Rail) {
    private val way get() = plan.way
    private val lanes = plan.lanes.map(middle::beside)
    private val starts = plan.starts.map(way::railThrough)

    /** The diagonals; null for those that are in their lane from the start. */
    private val diagonals: List<Rail?> = diagonals()

    val paths: List<List<Point>> = plan.starts.mapIndexed { i, start ->
        val diagonal = diagonals[i]
        if (diagonal == null) {
            listOf(start, start + way.step * stepsOut(i))
        } else {
            listOf(start, checkNotNull(starts[i].meet(diagonal)), checkNotNull(diagonal.meet(lanes[i])))
        }
    }

    /** How far on all tracks are in their lanes. */
    val ahead: Long = paths.maxOf { way.ahead(it.last()) }

    private fun stepsOut(i: Int): Int = (plan.exits[i] / way.stride).toRounded().toInt() + 1

    /** Those that go the same way over keep their distance: the one that is ahead of others in that turns first. */
    private fun diagonals(): List<Rail?> {
        val found = arrayOfNulls<Rail>(starts.size)
        fun isLeft(i: Int) = lanes[i].side < starts[i].side
        fun isRight(i: Int) = lanes[i].side > starts[i].side
        val left = way.turned(-1)
        val right = way.turned(1)
        for (i in starts.indices) {
            if (!isLeft(i)) continue
            val first = left.side(plan.starts[i] + way.step * stepsOut(i))
            val before = found.getOrNull(i - 1)?.takeIf { it.way == left }?.beside(plan.pitches[i - 1])?.side
            found[i] = Rail(left, maxOf(first, before ?: first))
        }
        for (i in starts.indices.reversed()) {
            if (!isRight(i)) continue
            val first = right.side(plan.starts[i] + way.step * stepsOut(i))
            val before = found.getOrNull(i + 1)?.takeIf { it.way == right }?.beside(-plan.pitches[i])?.side
            found[i] = Rail(right, minOf(first, before ?: first))
        }
        return found.toList()
    }

    /** The tracks up to where they are as far on as [ahead], though not all are in their lanes there. */
    fun cutAt(ahead: Long): List<List<Point>> = paths.indices.map { i ->
        val path = paths[i]
        val rails = listOfNotNull(starts[i], diagonals[i], if (diagonals[i] == null) null else lanes[i])
        val before = path.takeWhile { way.ahead(it) < ahead }
        if (before.isEmpty()) return@map listOf(path.first())
        before + checkNotNull(rails[before.lastIndex.coerceAtMost(rails.lastIndex)].cross(way, ahead))
    }
}

/** Finds ways for the middle of a bundle, with room at each corner for the tracks on its inner side. */
internal class TrunkFinder(
    /** How long a side has to be for each corner at its ends. */
    private val margin: Double,
    /** Whether corners come late, and not as soon as they can. */
    private val turnsLate: Boolean,
) {
    /** A way from [from], where the bundle goes [way], to [to] or as near to that as the bundle can turn. */
    fun lead(from: Point, way: Direction, to: Point): Polyline {
        val ahead = way.ahead(to - from) / way.stride
        val over = way.side(to - from) / way.stride
        val aside = abs(over)
        val turn = if (over < 0) -1 else 1
        val start = way.railThrough(from)
        val slant = way.turned(turn)
        val least = 2 * margin / DIAGONAL
        val isFar = aside >= least
        val rails: List<Rail> = when {
            !isFar || (ahead < margin + least && aside < least + margin) -> listOf(start)
            ahead - aside >= margin && !turnsLate -> listOf(start, slant.railThrough(on(start, from, margin)), way.railThrough(to))
                .takeIf { ahead - aside >= 2 * margin } ?: listOf(start, slant.railThrough(to))
            ahead - aside >= margin -> listOf(start, slant.railThrough(to))
            aside < least + margin -> listOf(start)
            else -> {
                val room = maxOf(ahead - margin, least)
                val cut = if (turnsLate) least else minOf(room, aside - margin)
                listOf(start, slant.railThrough(on(start, from, maxOf(ahead - cut, margin))), across(way.turned(2 * turn), from, to, start))
            }
        }
        val end = rails.last().let { rail ->
            rail.at(
                maxOf(
                    rail.way.ahead(to),
                    if (rails.size ==
                        1
                    ) {
                        rail.way.ahead(from)
                    } else {
                        Long.MIN_VALUE
                    },
                ),
            )
        }
        return joined(from, rails, end)
    }

    /** The rail through [to] across the way of [start], or as near to that as there is room for a corner in between. */
    private fun across(way: Direction, from: Point, to: Point, start: Rail): Rail {
        val nearest = on(start, from, margin + 2 * margin / DIAGONAL)
        return if (start.way.ahead(to) >= start.way.ahead(nearest)) way.railThrough(to) else way.railThrough(nearest)
    }

    private fun on(rail: Rail, from: Point, distance: Double): Point =
        rail.at(rail.way.ahead(from) + (distance * rail.way.stride).toRounded())

    /**
     * A way from [from], where the bundle goes [way], to [to], where it has to go [last]. Null where that would take more than a corner
     * or an offset.
     */
    fun link(from: Point, way: Direction, to: Point, last: Direction): Polyline? {
        val start = way.railThrough(from)
        val end = last.railThrough(to)
        val turn = (last.ordinal - way.ordinal + EIGHTHS + HALF_TURN).mod(EIGHTHS) - HALF_TURN
        val rails = when (abs(turn)) {
            0 -> if (start.side == end.side) listOf(start) else offset(start, from, end)
            1 -> listOf(start, end)
            2 -> chamfered(start, from, end, to, way.turned(turn / 2)) ?: return null
            else -> return null
        }
        val path = joined(from, rails, to)
        val isRoomy = (0 until path.segmentCount).all { i ->
            val corners = (if (i > 0) 1 else 0) + (if (i < path.segmentCount - 1) 1 else 0)
            val side = path.segment(i)
            (side.b - side.a).dot(rails[i].way.step) > 0 && side.length >= corners * margin - 1
        }
        return path.takeIf { isRoomy && path.segmentCount == rails.size }
    }

    private fun offset(start: Rail, from: Point, end: Rail): List<Rail> {
        val slant = start.way.turned(if (end.side < start.side) -1 else 1)
        return listOf(start, slant.railThrough(on(start, from, margin)), end)
    }

    /** The two rails with the longest diagonal between them that leaves room for the corners at its ends. */
    private fun chamfered(start: Rail, from: Point, end: Rail, to: Point, slant: Direction): List<Rail>? {
        val corner = start.meet(end) ?: return null
        val before = start.way.ahead(corner - from) / start.way.stride
        val after = end.way.ahead(to - corner) / end.way.stride
        val cut = minOf(before, after) - margin
        if (cut < 2 * margin / DIAGONAL) return null
        return listOf(start, slant.railThrough(on(start, from, before - cut)), end)
    }

    private fun joined(from: Point, rails: List<Rail>, to: Point): Polyline {
        val path = Polyline(listOf(from))
        rails.zipWithNext { a, b -> path.add(checkNotNull(a.meet(b))) }
        path.add(to)
        return path
    }

    private companion object {
        const val EIGHTHS = 8
        const val HALF_TURN = 3
    }
}
