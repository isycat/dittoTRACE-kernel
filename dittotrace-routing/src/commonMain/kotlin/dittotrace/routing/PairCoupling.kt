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
    for (i in 0 until positive.segmentCount) {
        if (positive.isArcSegment(i)) continue
        for (j in 0 until negative.segmentCount) {
            if (negative.isArcSegment(j)) continue
            val first = positive.segment(i)
            val second = negative.segment(j)
            if (!first.isNearlyParallelTo(second, DiffPair.PARALLEL_SLACK) || first.distanceTo(second) - form.width !in range) continue
            val (nearFirst, nearSecond) = first.commonWith(second) ?: continue
            val firstPiece = positiveTrack.pieceAlong(first)
            val secondPiece = negativeTrack.pieceAlong(second)
            sides += CoupledSides(nearFirst, first, i, nearSecond, second, j, firstPiece, secondPiece)
        }
    }
    return sides
}

/** The gap that the tracks keep for most of their way. */
fun DiffPair.usualGap(): Int {
    val lengths = HashMap<Int, Int>()
    for (sides in coupledSides()) {
        val first = sides.positivePiece as? RoutedSegment ?: continue
        val second = sides.negativePiece as? RoutedSegment ?: continue
        val gap = sides.negative.lineDistance(sides.positive.a) - (first.width + second.width) / 2
        val known = lengths.keys.filter { it >= gap - DiffPair.SAME_GAP && it < gap + DiffPair.SAME_GAP }.minOrNull() ?: gap
        lengths[known] = (lengths[known] ?: 0) + sides.negative.length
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
    for (side in sides) {
        if (side.negative.contains(at)) {
            return PairEnds(side.positivePiece, side.negativePiece, side.positive.lineProjection(at), at)
        }
        if (side.positive.contains(at)) {
            return PairEnds(side.positivePiece, side.negativePiece, at, side.negative.lineProjection(at))
        }
    }
    for (side in sides) {
        val first = positiveLine.path.segment(side.positiveIndex)
        val second = negativeLine.path.segment(side.negativeIndex)
        if (Direction.of(first) != Direction.of(second)) continue
        if (second.contains(at)) {
            return PairEnds(side.positivePiece, side.negativePiece, first.nearestPoint(first.lineProjection(at)), at)
        }
        if (first.contains(at)) {
            return PairEnds(side.positivePiece, side.negativePiece, at, second.nearestPoint(second.lineProjection(at)))
        }
    }
    val nearest = other.path.nearestPoint(at)
    return if (startsOnNegative) {
        PairEnds(other.pieceThrough(nearest), own.pieceThrough(at), nearest, at)
    } else {
        PairEnds(own.pieceThrough(at), other.pieceThrough(nearest), at, nearest)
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
