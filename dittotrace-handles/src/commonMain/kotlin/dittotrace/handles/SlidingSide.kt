package dittotrace.handles

import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.angleTo
import dittotrace.geometry.lineProjection

/**
 * The side from [a] to [b] of an outline between the corners [before] and [after]. It moves square to itself and its ends slide along
 * the sides next to it, which keep their directions.
 */
internal class SlidingSide(
    private val a: Point,
    private val b: Point,
    private val before: Point,
    private val after: Point,
    private val isTriangle: Boolean,
) {
    private val along = b - a
    private val across = along.perpendicular
    private val middle = Segment(a, b).center

    /** Where the sides next to this one would meet, beyond which it does not go. */
    private val meeting: Point? = Segment(a, before).crossing(Segment(b, after), endless = true)

    /** The ends of the side after it was moved by [way], when the corners next to it are at [beforeNow] and [afterNow]. */
    fun movedBy(way: Point, beforeNow: Point, afterNow: Point): Pair<Point, Point> {
        val center = squarely(middle + way)
        if (isFoldedBack(a, before) && isFoldedBack(b, after)) {
            val line = Segment(beforeNow, beforeNow + (a - before))
            return line.lineProjection(a + (center - middle)) to line.lineProjection(b + (center - middle))
        }
        val side = Segment(center - along / 2, center + along / 2)
        val start = side.crossing(Segment(beforeNow, beforeNow + (a - before)), endless = true) ?: (a + (center - middle))
        val end = side.crossing(Segment(afterNow, afterNow + (b - after)), endless = true) ?: (b + (center - middle))
        if (isTriangle) return start to end
        return Segment(end, afterNow).crossing(Segment(start, beforeNow))?.let { it to it } ?: (start to end)
    }

    /** The point nearest to [p] straight across from where the middle was, but not beyond where the side would vanish. */
    private fun squarely(p: Point): Point {
        val center = Segment(middle, middle + across).crossing(Segment(p, p + along), endless = true) ?: p
        val most = ((meeting ?: middle) - middle).dot(across)
        val isBeyond = !isTriangle && most != 0L && (center - middle).dot(across) / most.toDouble() > 1.0
        return if (isBeyond) checkNotNull(meeting) else center
    }

    private fun isFoldedBack(corner: Point, next: Point) = Segment(a, b).angleTo(Segment(corner, next)) < FOLDED

    private companion object {
        /** A side next to this one that is within this angle of its direction lies on top of it. */
        val FOLDED = Angle(10.0)
    }
}
