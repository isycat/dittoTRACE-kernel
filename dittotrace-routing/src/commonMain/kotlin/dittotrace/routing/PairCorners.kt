package dittotrace.routing

import dittotrace.geometry.Arc
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
import dittotrace.geometry.arcIndex
import dittotrace.geometry.first
import dittotrace.geometry.isArcSegment
import dittotrace.geometry.nextShape

/** Goes along both tracks of a pair, to put what stays of them into [target]. */
internal class PairCorners(private val target: MeanderedLine, private val positive: Polyline, private val negative: Polyline) {
    private var first = 0
    private var second = 0

    /** Adds the corners and arcs up to the shapes with these numbers. The track that has none left stays where it is. */
    fun addUpTo(firstEnd: Int, secondEnd: Int) {
        while (first in 0..firstEnd || second in 0..secondEnd) {
            val ownArc = arcAt(positive, first, firstEnd)
            val otherArc = arcAt(negative, second, secondEnd)
            if (ownArc == null || otherArc == null) addCorner(firstEnd, secondEnd)
            when {
                ownArc != null && otherArc == null -> addArcs(ownArc, nextArc(firstEnd, secondEnd, isSecond = true))
                ownArc == null && otherArc != null -> addArcs(nextArc(firstEnd, secondEnd, isSecond = false), otherArc)
                ownArc != null && otherArc != null -> addArcs(ownArc, otherArc)
            }
            if (first in 0..firstEnd) first = positive.nextShape(first)
            if (second in 0..secondEnd) second = negative.nextShape(second)
        }
    }

    private fun arcAt(path: Polyline, index: Int, end: Int): Arc? =
        if (index in 0..end && path.isArcSegment(index)) path.arcs[path.arcIndex(index)] else null

    private fun addCorner(firstEnd: Int, secondEnd: Int) = target.addCorner(
        if (first in 0..firstEnd) positive[first] else target.end(false) ?: positive.first(),
        if (second in 0..secondEnd) negative[second] else target.end(true) ?: negative.first(),
    )

    private fun addArcs(first: Arc?, second: Arc?) {
        fun path(arc: Arc?, isSecond: Boolean) = Polyline().also { path ->
            if (arc != null) path.add(arc) else target.end(isSecond)?.let { path.add(it) }
        }
        target.keep(path(first, false), path(second, true))
    }

    /** Goes on along the one track, corner by corner, to its next arc, while the other waits before an arc. */
    private fun nextArc(firstEnd: Int, secondEnd: Int, isSecond: Boolean): Arc? {
        while (if (isSecond) second in 0..secondEnd else first in 0..firstEnd) {
            if (isSecond) second = negative.nextShape(second) else first = positive.nextShape(first)
            val arc = if (isSecond) arcAt(negative, second, secondEnd) else arcAt(positive, first, firstEnd)
            if (arc != null) return arc
            addCorner(firstEnd, secondEnd)
        }
        return null
    }
}
