package dittotrace.snapping

import dittotrace.geometry.Box
import dittotrace.geometry.BoxTree
import dittotrace.geometry.Point
import dittotrace.maths.rounded
import dittotrace.model.Uuid
import dittotrace.snapping.SnapCandidate.Nature
import dittotrace.snapping.SnapCandidate.Tier
import kotlin.math.abs

/** Boxes and points to line up with, in order along both axes. */
internal class SnapLayout(private val bounds: List<SnapBounds>, private val points: List<SnapPoint>) {
    private val tree = BoxTree.of(bounds.map { it.bounds })
    private val sides = Axis.entries.map { axis ->
        List(SIDES) { side -> Row(IntArray(bounds.size) { axis.side(bounds[it].bounds, side) }) { bounds[it].id } }
    }
    private val rows = Axis.entries.map { axis -> Row(IntArray(points.size) { axis.of(points[it].at) }) { points[it].id } }

    fun alignments(source: SnapSource, radius: Int): List<SnapCandidate> {
        val moving = source.boundsNow ?: return emptyList()
        return Axis.entries.flatMap { axis ->
            val aligned = sideAlignments(axis, source, moving, radius)
            val lined = if (source.held == SnapSource.Held.Anchor) pointAlignments(axis, source, moving, radius) else emptyList()
            (aligned + lined).sortedWith(compareBy({ it.affinity }, { it.offset }, { it.id })).take(MOST_ALIGNED)
        }
    }

    private fun sideAlignments(axis: Axis, source: SnapSource, moving: Box, radius: Int): List<SnapCandidate> {
        val proposals = ArrayList<Proposal>()
        val here = axis.of(source.at)
        for (side in 0 until SIDES) {
            for (its in 0 until SIDES) {
                val from = axis.side(moving, side)
                val affinity = axis.affinity(source.held, side, its)
                sides[axis.ordinal][its].nearest(from, radius, MOST_ALIGNED, {
                    source.canUse(bounds[it].id, bounds[it].parent)
                }) { index, at ->
                    proposals += Proposal(bounds[index], side, its, affinity, at, at - from)
                }
            }
        }
        proposals.sortWith(compareBy({ it.affinity }, { it.distance }, { it.target.id }, { it.side }, { it.its }))
        return proposals.take(MOST_ALIGNED).map {
            val box = it.target.bounds
            SnapCandidate(
                id = it.target.id.derived(axis.boundsKind, it.side * SIDES + it.its),
                tier = Tier.OBJECT,
                nature = Nature.LAYOUT,
                place = axis.place(here + it.shift),
                offset = it.distance.toDouble() / maxOf(1, radius),
                affinity = it.affinity,
                guides = listOf(
                    SnapGuide(
                        axis.point(it.at, minOf(axis.acrossLow(moving), axis.acrossLow(box))),
                        axis.point(it.at, maxOf(axis.acrossHigh(moving), axis.acrossHigh(box))),
                    ),
                ),
            )
        }
    }

    private fun pointAlignments(axis: Axis, source: SnapSource, moving: Box, radius: Int): List<SnapCandidate> = buildList {
        val here = axis.of(source.at)
        rows[axis.ordinal].nearest(here, radius, MOST_ALIGNED, { source.canUse(points[it].id, points[it].parent) }) { index, at ->
            val across = axis.across(points[index].at)
            add(
                SnapCandidate(
                    id = points[index].id.derived(axis.pointKind),
                    tier = Tier.OBJECT,
                    nature = Nature.LAYOUT,
                    place = axis.place(at),
                    offset = abs(at - here).toDouble() / maxOf(1, radius),
                    guides = listOf(
                        SnapGuide(
                            axis.point(at, minOf(axis.acrossLow(moving), across)),
                            axis.point(at, maxOf(axis.acrossHigh(moving), across)),
                        ),
                    ),
                ),
            )
        }
    }

    fun gaps(source: SnapSource, radius: Int): List<SnapCandidate> {
        val moving = source.boundsNow ?: return emptyList()
        return Axis.entries.flatMap {
            gapsAlong(it, source, moving, radius)
        }.sortedWith(compareBy({ it.offset }, { it.id })).take(MOST_GAPS)
    }

    private fun gapsAlong(axis: Axis, source: SnapSource, moving: Box, radius: Int): List<SnapCandidate> {
        val row = ArrayList<SnapBounds>()
        tree.forEach(axis.strip(moving)) { index ->
            val target = bounds[index]
            val isBeside =
                axis.acrossLow(target.bounds) < axis.acrossHigh(moving) && axis.acrossLow(moving) < axis.acrossHigh(target.bounds)
            if (isBeside && source.canUse(target.id, target.parent)) row.add(target)
        }
        row.sortWith(compareBy({ axis.low(it.bounds) }, { it.id }))
        val found = ArrayList<SnapCandidate>()
        val size = axis.high(moving) - axis.low(moving)
        for (i in 1 until row.size) {
            val first = row[i - 1]
            val second = row[i]
            val gap = axis.low(second.bounds) - axis.high(first.bounds)
            if (gap < 0 || first.parent != second.parent) continue
            val gaps = Gaps(axis, first, second, moving, radius) { found.add(it) }
            if (gap >= size) {
                val middle = ((axis.high(first.bounds).toDouble() + axis.low(second.bounds)) / 2).rounded()
                gaps.offer(axis.equalGapKind, 0, middle - axis.side(moving, 1), axis.of(source.at))
            }
            if (i + 1 == row.size || axis.high(second.bounds) + gap + size <= axis.low(row[i + 1].bounds)) {
                gaps.offer(axis.copiedGapKind, 1, axis.high(second.bounds) + gap - axis.low(moving), axis.of(source.at))
            }
            if (i == 1 || axis.high(row[i - 2].bounds) + gap + size <= axis.low(first.bounds)) {
                gaps.offer(axis.copiedGapKind, -1, axis.low(first.bounds) - gap - axis.high(moving), axis.of(source.at))
            }
        }
        return found
    }

    /** What can be made of the gap between two neighbours. */
    private class Gaps(
        val axis: Axis,
        val first: SnapBounds,
        val second: SnapBounds,
        val moving: Box,
        val radius: Int,
        val add: (SnapCandidate) -> Unit,
    ) {
        private val low = axis.low(first.bounds)
        private val start = axis.high(first.bounds)
        private val end = axis.low(second.bounds)
        private val high = axis.high(second.bounds)
        private val across = maxOf(axis.acrossHigh(first.bounds), axis.acrossHigh(second.bounds))

        /** The moved box shifted by [shift], where it goes before the neighbours, between them or after them, as [branch] says. */
        fun offer(kind: SnapId.Kind, branch: Int, shift: Int, here: Int) {
            if (abs(shift) > radius) return
            val from = axis.low(moving) + shift
            val to = axis.high(moving) + shift
            val guides = when {
                branch < 0 -> listOf(guide(to, low), guide(start, end))
                branch > 0 -> listOf(guide(start, end), guide(high, from))
                else -> listOf(guide(start, from), guide(to, end))
            }
            val id = SnapId.crossing(first.id, second.id, branch).copy(kind = kind)
            val offset = abs(shift).toDouble() / maxOf(1, radius)
            add(SnapCandidate(id, Tier.OBJECT, Nature.LAYOUT, axis.place(here + shift), offset, guides = guides))
        }

        private fun guide(from: Int, to: Int) = SnapGuide(axis.point(from, across), axis.point(to, across), isGap = true)
    }

    private class Proposal(val target: SnapBounds, val side: Int, val its: Int, val affinity: Int, val at: Int, val shift: Int) {
        val distance: Int get() = abs(shift)
    }

    private companion object {
        const val SIDES = 3

        /** How many candidates are offered on each axis for lining up, and how many for equal gaps. */
        const val MOST_ALIGNED = 64
        const val MOST_GAPS = 128

        fun SnapSource.canUse(id: SnapId, parent: Uuid?) = id !in moving && (item == null || parent != item)
    }
}

/** Places along an axis in order, those at the same place in the order of their names. */
private class Row(places: IntArray, id: (Int) -> SnapId) {
    private val order = places.indices.sortedWith(compareBy({ places[it] }, { id(it) })).toIntArray()
    private val sorted = IntArray(places.size) { places[order[it]] }

    /** Visits what is within [radius] of [from], the nearest first, until at least [count] that are [wanted] have been visited. */
    inline fun nearest(from: Int, radius: Int, count: Int, wanted: (Int) -> Boolean, visit: (index: Int, at: Int) -> Unit) {
        var up = firstNotBelow(from.toLong())
        var down = up
        var left = count
        while (left > 0) {
            val above = if (up < sorted.size) sorted[up].toLong() - from else Long.MAX_VALUE
            val below = if (down > 0) from.toLong() - sorted[down - 1] else Long.MAX_VALUE
            val distance = minOf(above, below)
            if (distance > radius) return
            if (above == distance) {
                val end = firstNotBelow(sorted[up] + 1L)
                left -= visitRun(up, end, count, wanted, visit)
                up = end
            }
            if (below == distance) {
                val start = firstNotBelow(sorted[down - 1].toLong())
                left -= visitRun(start, down, count, wanted, visit)
                down = start
            }
        }
    }

    /** Visits up to [most] that are [wanted] among the places in the order from [from] until [end], and gives how many it did. */
    private inline fun visitRun(from: Int, end: Int, most: Int, wanted: (Int) -> Boolean, visit: (index: Int, at: Int) -> Unit): Int {
        var visited = 0
        var at = from
        while (at < end && visited < most) {
            val index = order[at]
            if (wanted(index)) {
                visit(index, sorted[at])
                visited++
            }
            at++
        }
        return visited
    }

    private fun firstNotBelow(place: Long): Int {
        var low = 0
        var high = sorted.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (sorted[middle] < place) low = middle + 1 else high = middle
        }
        return low
    }
}

private enum class Axis(
    val boundsKind: SnapId.Kind,
    val pointKind: SnapId.Kind,
    val equalGapKind: SnapId.Kind,
    val copiedGapKind: SnapId.Kind,
) {
    X(SnapId.Kind.BOUNDS_X, SnapId.Kind.POINT_X, SnapId.Kind.EQUAL_GAP_X, SnapId.Kind.COPIED_GAP_X),
    Y(SnapId.Kind.BOUNDS_Y, SnapId.Kind.POINT_Y, SnapId.Kind.EQUAL_GAP_Y, SnapId.Kind.COPIED_GAP_Y),
    ;

    fun of(p: Point): Int = if (this == X) p.x else p.y

    fun across(p: Point): Int = if (this == X) p.y else p.x

    fun low(box: Box): Int = if (this == X) box.left else box.top

    fun high(box: Box): Int = if (this == X) box.right else box.bottom

    fun acrossLow(box: Box): Int = if (this == X) box.top else box.left

    fun acrossHigh(box: Box): Int = if (this == X) box.bottom else box.right

    /** The low side, the middle or the high side of a box. */
    fun side(box: Box, side: Int): Int = when (side) {
        0 -> low(box)
        1 -> of(box.center)
        else -> high(box)
    }

    fun point(along: Int, across: Int): Point = if (this == X) Point(along, across) else Point(across, along)

    fun place(at: Int): SnapPlace = if (this == X) SnapPlace.AtX(at) else SnapPlace.AtY(at)

    /** Everything beside [box] along the axis, however far away. */
    fun strip(box: Box): Box =
        if (this == X) Box(Int.MIN_VALUE, box.top, Int.MAX_VALUE, box.bottom) else Box(box.left, Int.MIN_VALUE, box.right, Int.MAX_VALUE)
}

private fun Axis.affinity(held: SnapSource.Held?, side: Int, its: Int): Int = when (held) {
    null -> 0
    is SnapSource.Held.Bounds -> (if (this == Axis.X) held.x else held.y).let { if (side == it && its == it) 0 else 1 }
    SnapSource.Held.Anchor -> 1
}
