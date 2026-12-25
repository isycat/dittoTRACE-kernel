package dittotrace.routing

import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.distanceTo
import dittotrace.geometry.first
import dittotrace.geometry.indexOf
import dittotrace.geometry.isNearlyInLineWith
import dittotrace.geometry.last
import dittotrace.geometry.replace
import dittotrace.geometry.squaredDistanceTo

/** One of several tracks that are dragged together. */
internal class Strand(
    /** The track in the world, with links to its pieces. */
    val line: Line,
    /** The shape that is dragged: that of [line], but for bends where a pair makes room for something. */
    var path: Polyline,
    /** The side that is dragged. */
    var side: Int = -1,
) {
    /** Which end is dragged where ends are; null where neither was chosen. */
    var takesLast: Boolean? = null

    /** Whether it was taken hold of on this very track. */
    var isHit: Boolean = false
    val isHitAtEnd: Boolean get() = isHit && takesLast != null && !isHitAtSide
    var isHitAtSide: Boolean = false
    var toEnd: Int = Int.MAX_VALUE
    var toSide: Int = Int.MAX_VALUE
    val held: Segment get() = path.segment(side)

    /** Tells where the pointer at [at] has hold of this track, of which [items] were chosen. */
    fun takeHold(at: Point, items: List<RoutedItem>) {
        val reach = line.width / 2
        val segments = items.mapNotNull { (it as? RoutedSegment)?.segment }
        takeEnd(at, segments, reach)
        if (side < 0) {
            val sides = 0 until path.segmentCount
            side = sides.firstOrNull { i -> segments.any { it.isSameAs(path.segment(i)) } }
                ?: sides.minBy { path.segment(it).squaredDistanceTo(at) }
        }
        val distance = held.distanceTo(at)
        toSide = distance + reach
        if (distance < reach && !isHit) {
            isHit = true
            isHitAtSide = true
            toSide = 0
        }
    }

    /** Takes hold of the end that is on one of [segments]. */
    private fun takeEnd(at: Point, segments: List<Segment>, reach: Int) {
        fun isChosen(p: Point) = segments.any { it.a == p || it.b == p }
        val toFirst = path.first().distanceTo(at).toInt()
        val toLast = path.last().distanceTo(at).toInt()
        toEnd = minOf(toFirst, toLast)
        val hasFirst = isChosen(path.first())
        val hasLast = isChosen(path.last())
        if (!hasFirst && !hasLast) return
        val isLast = if (hasFirst && hasLast) toFirst >= toLast else hasLast
        takesLast = isLast
        side = if (isLast) path.segmentCount - 1 else 0
        toEnd = if (isLast) toLast else toFirst
        if (toEnd <= reach) {
            isHit = true
            toEnd = 0
        }
    }
}

/** The tracks that [items] are pieces of, each once, and with [withPairs] the partners of those that run in pairs. */
internal fun World.strandsOf(items: List<RoutedItem>, withPairs: Boolean): List<Strand> {
    val strands = ArrayList<Strand>()
    for (item in items) {
        if (item !is LinkedItem || item is RoutedVia || strands.any { it.line.isLinkedTo(item) }) continue
        val pair = if (withPairs && rules.coupledNet(item.net) != null) pairOf(item)?.let { straightened(it, item) } else null
        if (pair != null) strands += pair else strands += lineOf(item).let { Strand(it, it.path.copy()) }
    }
    return strands
}

/** The tracks of [pair] without the bends that part the run of coupled sides that [piece] is one of, or null where it is in none. */
private fun World.straightened(pair: DiffPair, piece: LinkedItem): List<Strand>? {
    val positive = pair.positiveLine
    val negative = pair.negativeLine
    if (!positive.isLinked || !negative.isLinked) return null
    val limits = rules.limits(RoutingConstraint.PAIR_GAP, positive.links.first(), negative.links.first(), pair.layers.start)
    val sides = pair.coupledSides(limits?.let { GapRange(it.least, it.preferred, it.most) } ?: pair.form.gaps)
    val at = sides.indexOfLast { it.positive.piece === piece || it.negative.piece === piece }
    if (at < 0) return null
    fun isInLine(index: Int) = sides[index].let {
        it.negative.part.isNearlyInLineWith(sides[at].negative.part, DiffPair.PARALLEL_SLACK) &&
            it.positive.part.isNearlyInLineWith(sides[at].positive.part, DiffPair.PARALLEL_SLACK)
    }
    val start = (at - 1 downTo 0).takeWhile(::isInLine).lastOrNull() ?: at
    val end = (at + 1 until sides.size).takeWhile(::isInLine).lastOrNull() ?: at
    val new = listOf(
        straightened(positive, sides[start].positive.whole, sides[end].positive.whole),
        straightened(negative, sides[start].negative.whole, sides[end].negative.whole),
    )
    return new.filterNotNull().takeIf { it.size == 2 }
}

private fun straightened(line: Line, first: Segment, last: Segment): Strand? {
    val (from, to) = listOf(first.a to last.a, first.a to last.b, first.b to last.a, first.b to last.b)
        .maxBy { (a, b) -> a.squaredDistanceTo(b) }
    val start = line.path.indexOf(from)
    val end = line.path.indexOf(to)
    if (start < 0 || end <= start) return null
    val path = line.path.copy()
    path.replace(start, end, Polyline(listOf(from, to)))
    return Strand(line, path, side = start)
}
