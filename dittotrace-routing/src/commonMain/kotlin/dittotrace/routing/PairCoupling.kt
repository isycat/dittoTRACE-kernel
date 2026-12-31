package dittotrace.routing

import dittotrace.geometry.Direction
import dittotrace.geometry.Point
import dittotrace.geometry.contains
import dittotrace.geometry.isArcSegment
import dittotrace.geometry.isNearlyParallelTo
import dittotrace.geometry.lineDistance
import dittotrace.geometry.lineProjection
import dittotrace.geometry.nearestPoint

/** The straight sides that run next to each other within [gaps], or with null anywhere up to a small share of the width. */
fun DiffPair.coupledSides(gaps: GapRange? = form.gaps): List<CoupledSides> {
    var range = gaps ?: GapRange(0, null, (form.width * DiffPair.COUPLED_SHARE).toInt())
    val preferred = range.preferred ?: range.least ?: 0
    range = GapRange(range.least ?: (preferred - DiffPair.GAP_SLACK), range.preferred, range.most ?: (preferred + DiffPair.GAP_SLACK))
    val sides = ArrayList<CoupledSides>()
    val others = (0 until negative.segmentCount).filterNot(negative::isArcSegment)
    for (i in (0 until positive.segmentCount).filterNot(positive::isArcSegment)) {
        for (j in others) coupledSides(i, j, range)?.let { sides += it }
    }
    return sides
}

/** The sides [i] and [j], where they run next to each other with a gap in [range]. */
private fun DiffPair.coupledSides(i: Int, j: Int, range: GapRange): CoupledSides? {
    val first = positive.segment(i)
    val second = negative.segment(j)
    if (!first.isNearlyParallelTo(second, DiffPair.PARALLEL_SLACK) || first.distanceTo(second) - form.width !in range) return null
    val (nearFirst, nearSecond) = first.commonWith(second) ?: return null
    return CoupledSides(
        CoupledSide(nearFirst, first, i, positiveTrack.pieceAlong(first)),
        CoupledSide(nearSecond, second, j, negativeTrack.pieceAlong(second)),
    )
}

/** The gap that the tracks keep for most of their way. */
fun DiffPair.usualGap(): Int {
    val lengths = HashMap<Int, Int>()
    for (sides in coupledSides()) {
        val first = sides.positive.piece as? RoutedSegment ?: continue
        val second = sides.negative.piece as? RoutedSegment ?: continue
        val gap = sides.negative.part.lineDistance(sides.positive.part.a) - (first.width + second.width) / 2
        val known = lengths.keys.filter { it >= gap - DiffPair.SAME_GAP && it < gap + DiffPair.SAME_GAP }.minOrNull() ?: gap
        lengths[known] = (lengths[known] ?: 0) + sides.negative.part.length
    }
    return lengths.entries.sortedBy { it.key }.maxByOrNull { it.value }?.key ?: 0
}

/** Where a pair can branch off that starts next to [p] on [start], a piece of one of the tracks. */
fun DiffPair.endsNear(start: RoutedSegment, p: Point): PairEnds {
    val startsOnNegative = negativeLine.isLinkedTo(start)
    val own = if (startsOnNegative) negativeLine else positiveLine
    val other = if (startsOnNegative) positiveLine else negativeLine
    val at = own.path.nearestPoint(p)
    val sides = coupledSides()
    val coupled = sides.firstNotNullOfOrNull { it.endsAt(at) } ?: sides.firstNotNullOfOrNull { endsBeside(it, at) }
    if (coupled != null) return coupled
    val nearest = other.path.nearestPoint(at)
    return if (startsOnNegative) {
        PairEnds(other.pieceThrough(nearest), own.pieceThrough(at), nearest, at)
    } else {
        PairEnds(own.pieceThrough(at), other.pieceThrough(nearest), at, nearest)
    }
}

/** The ends on the parts next to each other, one of which goes through [at]. */
private fun CoupledSides.endsAt(at: Point): PairEnds? = when {
    negative.part.contains(at) -> PairEnds(positive.piece, negative.piece, positive.part.lineProjection(at), at)
    positive.part.contains(at) -> PairEnds(positive.piece, negative.piece, at, negative.part.lineProjection(at))
    else -> null
}

/** The ends on the whole [sides], where they go the same way and one of them goes through [at]. */
private fun DiffPair.endsBeside(sides: CoupledSides, at: Point): PairEnds? {
    val first = positiveLine.path.segment(sides.positive.index)
    val second = negativeLine.path.segment(sides.negative.index)
    val isSameWay = Direction.of(first) == Direction.of(second)
    return when {
        !isSameWay -> null
        second.contains(at) -> PairEnds(sides.positive.piece, sides.negative.piece, first.nearestPoint(first.lineProjection(at)), at)
        first.contains(at) -> PairEnds(sides.positive.piece, sides.negative.piece, at, second.nearestPoint(second.lineProjection(at)))
        else -> null
    }
}

/** What a pair that goes on from here starts at. */
fun DiffPair.ends(): PairEnds {
    val firstVia = positiveVia
    val secondVia = negativeVia
    if (firstVia != null && secondVia != null) return PairEnds(firstVia, secondVia, firstVia.at, secondVia.at)
    val first = positiveLine
    val second = negativeLine
    fun last(line: Line) = line.path.segment(line.path.segmentCount - 1)
    return PairEnds(
        if (first.isLinked) first.links.last() else RoutedSegment.of(first, last(first)),
        if (first.isLinked) second.links.last() else RoutedSegment.of(second, last(second)),
        last(first).b,
        last(second).b,
    )
}
