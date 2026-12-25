package dittotrace.routing

import dittotrace.geometry.Corner
import dittotrace.geometry.Direction
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.cornerTrace
import dittotrace.geometry.isNearlyParallelTo
import dittotrace.geometry.lineProjection
import dittotrace.geometry.replace
import dittotrace.geometry.reversed
import dittotrace.geometry.simplifyOnce
import kotlin.math.abs

/** Makes both tracks of a pair shorter and simpler together. They may lose a tenth of their coupled length each time. */
class PairOptimizer(private val world: World) {
    fun optimize(pair: DiffPair) {
        var positiveStep = pair.positive.segmentCount - 2
        var negativeStep = pair.negative.segmentCount - 2
        while (true) {
            positiveStep = minOf(positiveStep, pair.positive.segmentCount - 2)
            negativeStep = minOf(negativeStep, pair.negative.segmentCount - 2)
            if (positiveStep < 1 && negativeStep < 1) return
            val isPositiveDone = positiveStep > 1 && merge(pair, true, positiveStep)
            val isNegativeDone = negativeStep > 1 && merge(pair, false, negativeStep)
            if (!isPositiveDone && !isNegativeDone) {
                positiveStep--
                negativeStep--
            }
        }
    }

    /** Takes a shorter way for one track over [step] and more of its sides, with the other next to it. Whether there is one. */
    private fun merge(pair: DiffPair, isPositive: Boolean, step: Int): Boolean {
        val path = if (isPositive) pair.positive else pair.negative
        val other = if (isPositive) pair.negative else pair.positive
        val before = coupledLength(path, other, pair.form) ?: 0
        val least = before - before / BUDGET_SHARE
        for (n in 1 until path.segmentCount - 1 - step) {
            val first = path.segment(n)
            val last = path.segment(n + step)
            val way = Direction.of(first)
            val lastWay = Direction.of(last)
            if (way == null || lastWay == null || way.cornerWith(lastWay) != Corner.OBTUSE) continue
            val shorter = cornerTrace(first.a, last.b, way.isDiagonal)
            val new = path.copy().also { it.replace(n, n + step + 1, shorter) }
            val beside = beside(pair, isPositive, new, shorter, other)
            val partner = beside ?: other
            if ((coupledLength(new, partner, pair.form) ?: 0) < least) continue
            if (beside == null && !isFree(pair, isPositive, new, other)) continue
            val tidy = new.simplifyOnce()
            val tidyPartner = partner.simplifyOnce()
            if (isPositive) pair.setPaths(tidy, tidyPartner) else pair.setPaths(tidyPartner, tidy)
            return true
        }
        return false
    }

    /** [other] with a part that goes along [shorter], a part of [path], the way that is coupled the longest. */
    private fun beside(pair: DiffPair, isPositive: Boolean, path: Polyline, shorter: Polyline, other: Polyline): Polyline? {
        val side = shorter.segment(0)
        val isDiagonal = Direction.of(side)?.isDiagonal == true
        var longest = -1L
        var best: Polyline? = null
        for (from in coupledCorners(pair, side, other)) {
            for (to in 1 until other.lastIndex) {
                if (abs(from - to) <= 1) continue
                val part = cornerTrace(other[from], other[to], isDiagonal)
                val length = coupledLength(path, part, pair.form) ?: 0
                if (length <= longest) continue
                val new = other.copy()
                if (from < to) new.replace(from, to, part) else new.replace(to, from, part.reversed())
                if (!isFree(pair, isPositive, path, new)) continue
                longest = length
                best = new
            }
        }
        return best
    }

    /** The starts of the sides of [other] that run along [side] at the distance that pairs keep. */
    private fun coupledCorners(pair: DiffPair, side: Segment, other: Polyline): List<Int> = (0 until other.segmentCount).filter { i ->
        val segment = other.segment(i)
        segment.isNearlyParallelTo(side) && (segment.lineProjection(side.a) - side.a).length - pair.form.width in pair.form.gaps
    }

    private fun isFree(pair: DiffPair, isPositive: Boolean, path: Polyline, other: Polyline): Boolean {
        val line = (if (isPositive) pair.positiveLine else pair.negativeLine).like(path)
        val partner = (if (isPositive) pair.negativeLine else pair.positiveLine).like(other)
        return !world.isInWay(line, partner, line.layers.start, ObstacleSearch.ALL, null) &&
            world.firstObstacle(line) == null && world.firstObstacle(partner) == null
    }

    private companion object {
        const val BUDGET_SHARE = 10
    }
}
