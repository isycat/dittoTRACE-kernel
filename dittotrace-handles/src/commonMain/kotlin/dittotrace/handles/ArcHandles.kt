package dittotrace.handles

import dittotrace.drawing.Figure
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.isStraightArc
import dittotrace.geometry.nearestPoint
import dittotrace.geometry.resized
import dittotrace.geometry.rounded
import dittotrace.geometry.toReal
import dittotrace.maths.rounded
import kotlin.math.abs

/** The start, the middle, the end and the centre of an arc, of which [hold] stays when another is moved. */
internal class ArcHandles<T>(figure: Figure.Arc, private val hold: ArcHold, private val least: Int, made: (Figure) -> T) :
    PointHandles<Figure.Arc, T>(figure, made) {
    override fun Figure.Arc.points() = listOf(start to false, mid to false, end to false, center to false)

    override fun Figure.Arc.with(index: Int, to: Point): Figure.Arc = when (index) {
        CENTER -> if (hold == ArcHold.ENDS) betweenEnds(to) else moved(to - center) as Figure.Arc
        MIDDLE -> if (hold == ArcHold.ENDS) through(to) else withRadius((to - center).length)
        else -> withEnd(isStart = index == 0, to)
    }

    private fun Figure.Arc.withEnd(isStart: Boolean, to: Point): Figure.Arc {
        fun ends(moved: Point, other: Point, center: Point = this.center) =
            if (isStart) Figure.Arc.about(center, moved, other) else Figure.Arc.about(center, other, moved)
        val old = if (isStart) start else end
        val other = if (isStart) end else start
        // On the centre itself there is no direction to go in.
        val arm = if (to == center) old - center else to - center
        return when (hold) {
            ArcHold.CENTER -> maxOf(arm.length, least).let {
                ends(center + arm.resized(it), center + (other - center).resized(it))
            }
            ArcHold.CIRCLE -> ends(center + arm.resized(radius), other)
            ArcHold.ENDS -> centerBeside(other, to)?.let { ends(to, other, it) } ?: this
        }
    }

    private fun Figure.Arc.withRadius(length: Int): Figure.Arc {
        val radius = maxOf(length, least)
        return Figure.Arc.about(center, center + (start - center).resized(radius), center + (end - center).resized(radius))
    }

    /** This with its centre as near to [p] as it can be, straight beside or above that. */
    private fun Figure.Arc.betweenEnds(p: Point): Figure.Arc {
        val middle = (start.toReal() + end.toReal()) / 2.0
        val across = (end - start).toReal().perpendicular
        val places = listOfNotNull(
            ((p.y - middle.y) / across.y).takeIf { across.y != 0.0 },
            ((p.x - middle.x) / across.x).takeIf { across.x != 0.0 },
        ).map { middle + across * it }
        val nearest = places.minByOrNull { (it - p.toReal()).squaredLength } ?: return this
        return Figure.Arc.about(nearest.rounded(), start, end)
    }

    /** This with its middle as near to [p] as it can be, on the side of the ends where it is. */
    private fun Figure.Arc.through(p: Point): Figure.Arc {
        val middle = Segment(start, end).center
        val out = mid - middle
        val chord = (end - start).length
        val reach = (p - middle).length.toLong() + chord
        val way = Segment(
            middle + out.resized(chord / JUST_OFF),
            middle + out.resized(minOf(reach, Int.MAX_VALUE / 2L).toInt()),
        )
        val new = way.nearestPoint(p)
        return if (isStraightArc(start, new, end)) this else Figure.Arc.through(start, new, end)
    }

    /**
     * The centre of the arc that ends at [to] and goes through [fixed] in the direction in which this one does: the centre slides along
     * the radius to [fixed]. Null where the arc would be all but straight.
     */
    private fun Figure.Arc.centerBeside(fixed: Point, to: Point): Point? {
        val arm = (fixed - center).toReal()
        val radius = arm.length
        if (radius == 0.0 || to == center) return null
        val along = arm / radius
        val towards = (mid - center).toReal().let { it - along * it.dot(along) }
        if (towards.length == 0.0) return null
        val across = towards / towards.length
        val goal = (to - center).toReal()
        val y = goal.dot(across)
        // Beyond the fixed end the arc is the mirror image of one on this side.
        val isBeyond = goal.dot(along) > radius
        val x = goal.dot(along).let { if (isBeyond) 2 * radius - it else it }
        val shift = (radius * radius - x * x - y * y) / (2 * x - 2 * radius)
        val way = if (isBeyond) 2 * radius + shift else -shift
        return if (x == radius || abs(y / (radius - x)) > STEEPEST) null else (center.toReal() + along * way).rounded()
    }

    private companion object {
        const val MIDDLE = 1
        const val CENTER = 3

        /** The middle of an arc stays this part of the distance between its ends off the line between them. */
        const val JUST_OFF = 100

        /** How steeply an arc may leave its end. Beyond that its centre would be too far away. */
        const val STEEPEST = 50.0
    }
}
