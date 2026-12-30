package dittotrace.board.constraints

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.drawing.Figure
import dittotrace.geometry.RealPoint
import dittotrace.geometry.toReal
import dittotrace.solver.Apart
import dittotrace.solver.CirclesTouch
import dittotrace.solver.Distance
import dittotrace.solver.LineAt
import dittotrace.solver.LineTouchesCircle
import dittotrace.solver.PointAt
import dittotrace.solver.Relation
import kotlin.math.abs

/**
 * Where [a] and [b], places or whole lines, circles and arcs, are nearest to each other, a line going on past its ends. From the middle
 * of a line to another. Null where one of them is nothing of that, or where a circle has its middle at the other.
 */
fun Board.gapBetween(a: Constraint.Member, b: Constraint.Member): Pair<RealPoint, RealPoint>? {
    val (first, second) = (sideOf(a) ?: return null) to (sideOf(b) ?: return null)
    return first.to(second) ?: second.to(first)?.let { (from, to) -> to to from }
}

/** One side of a gap. */
private sealed interface GapSide {
    class Place(val at: RealPoint) : GapSide

    class Straight(val start: RealPoint, val end: RealPoint) : GapSide {
        val middle get() = (start + end) / 2.0

        fun nearest(to: RealPoint): RealPoint {
            val way = end - start
            return start + way * ((to - start).dot(way) / way.squaredLength)
        }
    }

    class Round(val centre: RealPoint, val radius: Double) : GapSide {
        fun nearest(to: RealPoint): RealPoint? = (to - centre).takeIf { it.length > 0 }?.let { centre + it * (radius / it.length) }
    }

    /** From here to [other], or null where that is worked out from the other side. */
    fun to(other: GapSide): Pair<RealPoint, RealPoint>? = when {
        this is Place && other is Place -> at to other.at
        this is Place && other is Straight -> at to other.nearest(at)
        this is Place && other is Round -> other.nearest(at)?.let { at to it }
        this is Straight && other is Straight -> nearest(other.middle) to other.middle
        this is Straight && other is Round -> nearest(other.centre).let { on -> other.nearest(on)?.let { on to it } }
        this is Round && other is Round -> facing(other)
        else -> null
    }
}

/** Between two circles: out the same way where one is within the other, else towards each other. */
private fun GapSide.Round.facing(other: GapSide.Round): Pair<RealPoint, RealPoint> {
    val apart = other.centre - centre
    val way = if (apart.length > 0) apart / apart.length else UP_RIGHT
    if (apart.length >= abs(radius - other.radius)) return centre + way * radius to other.centre - way * other.radius
    val out = if (radius >= other.radius) way else -way
    return centre + out * radius to other.centre + out * other.radius
}

private val UP_RIGHT = RealPoint(1.0, -1.0).let { it / it.length }

private fun Board.sideOf(member: Constraint.Member): GapSide? {
    if (member.anchor != Constraint.Anchor.WHOLE) return positionOf(member)?.let { GapSide.Place(it.toReal()) }
    val figure = (handles[member.id]?.let(items::find) as? BoardShape)?.figure
    return when (figure) {
        is Figure.Segment -> GapSide.Straight(figure.start.toReal(), figure.end.toReal()).takeIf { figure.start != figure.end }
        is Figure.Circle -> GapSide.Round(figure.center.toReal(), figure.radius.toDouble())
        is Figure.Arc -> GapSide.Round(figure.center.toReal(), figure.radius.toDouble())
        else -> null
    }
}

/** What holds a gap between places, lines and circles, which are the [numbers] that they are now; [constant] makes a number that stays. */
internal class GapRelations(private val numbers: Numbers, private val constant: (Double) -> Int) {
    private val system = numbers.system

    /** [gap] from [point] to a line or a circle, on the side of it where the point is. */
    fun of(point: PointAt, to: Body, gap: Double): List<Relation>? =
        to.line?.let { listOf(beside(it, point, constant(gap))) } ?: to.circle?.let { circle ->
            val isInside = numbers.distance(point, circle.center) < system[circle.radius]
            val (wider, relation) = widened(circle.radius, if (isInside) -gap else gap)
            listOf(relation, Distance(point, circle.center, wider))
        }

    fun of(a: Body, b: Body, gap: Double): List<Relation>? {
        val line = a.line ?: b.line
        val other = if (a.line != null) b else a
        val second = other.line
        val circle = other.circle
        return when {
            line == null -> a.circle?.let { one -> b.circle?.let { rounds(one, it, gap) } }
            second != null -> constant(gap).let { listOf(beside(line, second.start, it, second), beside(line, second.end, it, second)) }
            circle != null -> widened(circle.radius, gap).let { (wider, relation) ->
                listOf(relation, beside(line, circle.center, wider))
            }
            else -> null
        }
    }

    /** One circle within the other where they are nearer to that than to being side by side. */
    private fun rounds(a: CircleAt, b: CircleAt, gap: Double): List<Relation> {
        val (outer, inner) = if (system[a.radius] >= system[b.radius]) a to b else b to a
        val (large, small) = system[outer.radius] to system[inner.radius]
        val apart = numbers.distance(a.center, b.center)
        val isInside = abs(apart - (large - small - gap)) < abs(apart - (large + small + gap))
        val (changed, relation) = widened(outer.radius, if (isInside) -gap else gap)
        return listOf(relation, CirclesTouch(outer.center, changed, inner.center, inner.radius, isInside))
    }

    /** [point] as far from [line] as the number [gap] says, on the side where it, or all of what it is [of], is. */
    private fun beside(line: LineAt, point: PointAt, gap: Int, of: LineAt? = null): Relation {
        val side = of?.let { side(line, it.start) + side(line, it.end) } ?: side(line, point)
        return LineTouchesCircle(line, point, gap, isRight = side > 0)
    }

    private fun side(line: LineAt, point: PointAt): Double {
        val (dx, dy) = system[line.end.x] - system[line.start.x] to system[line.end.y] - system[line.start.y]
        return dx * (system[point.y] - system[line.start.y]) - dy * (system[point.x] - system[line.start.x])
    }

    /** A number that is always [radius] and [by], and what keeps it that. */
    private fun widened(radius: Int, by: Double): Pair<Int, Relation> =
        system.add(system[radius] + by).let { it to Apart(radius, it, constant(by)) }
}
