package dittotrace.board.constraints

import dittotrace.board.Constraint
import dittotrace.board.Dimension
import dittotrace.geometry.Angle
import dittotrace.geometry.RealPoint
import dittotrace.maths.atan2
import dittotrace.maths.remainderNearZero
import dittotrace.model.Uuid
import dittotrace.solver.Apart
import dittotrace.solver.Between
import dittotrace.solver.CirclesTouch
import dittotrace.solver.Distance
import dittotrace.solver.EquallyLong
import dittotrace.solver.LineAt
import dittotrace.solver.LineTouchesCircle
import dittotrace.solver.LineTouchesEllipse
import dittotrace.solver.MiddleOnLine
import dittotrace.solver.OnEllipse
import dittotrace.solver.OnLine
import dittotrace.solver.Parallel
import dittotrace.solver.Perpendicular
import dittotrace.solver.PointAt
import dittotrace.solver.Relation
import dittotrace.solver.Same
import dittotrace.solver.Turned
import kotlin.math.PI
import kotlin.math.abs

/** Where the ends of lines and arcs lie on others by [constraints]. */
internal class Contacts(constraints: List<Constraint>) {
    private val ends = constraints.filter { it.isDriving && it.members.size == 2 && it.kind in JOINING }
        .groupBy { constraint -> constraint.members.mapTo(HashSet()) { it.id } }

    /** An end that both of the two items share. */
    fun between(a: Uuid, b: Uuid): Constraint.Member? =
        ends[setOf(a, b)]?.flatMap { it.members }?.find { it.anchor == Constraint.Anchor.START || it.anchor == Constraint.Anchor.END }

    private val touching = constraints.filter { it.isDriving && it.members.size == 2 && it.kind == Constraint.Kind.TANGENT }
        .mapTo(HashSet()) { constraint -> constraint.members.mapTo(HashSet()) { it.id } }

    /** The ends at which the arc [id] runs smoothly on into something that it touches there, with what that is. */
    fun smoothEnds(id: Uuid): Map<Constraint.Anchor, Uuid> = ends.filterKeys { id in it && it in touching }.flatMap { (pair, joints) ->
        joints.flatMap { it.members }.filter { it.id == id }.map { it.anchor to pair.first { other -> other != id } }
    }.toMap()

    private companion object {
        val JOINING = setOf(Constraint.Kind.COINCIDENT, Constraint.Kind.POINT_ON_LINE)
    }
}

/** Puts constraints on [bodies] into relations between their [numbers]. The numbers that no solution changes go to [constants]. */
internal class ConstraintRelations(
    private val bodies: Map<Uuid, Body>,
    private val numbers: Numbers,
    private val constants: MutableSet<Int>,
    private val contacts: Contacts,
) {
    private val system = numbers.system
    private val gaps = GapRelations(numbers, ::constant)

    /** What [constraint] says, null where it does not fit its items. */
    fun of(constraint: Constraint): List<Relation>? {
        val members = constraint.members
        val first = members.firstOrNull() ?: return null
        return when (constraint.kind) {
            Constraint.Kind.HORIZONTAL, Constraint.Kind.VERTICAL -> straight(constraint.kind, members)
            Constraint.Kind.FIXED_POSITION -> if (members.size == 1 && anchor(first) != null) emptyList() else null
            Constraint.Kind.FIXED_LENGTH -> fixedLength(constraint)
            Constraint.Kind.FIXED_RADIUS -> whole(first)?.circle?.radius?.takeIf { members.size == 1 }?.let { radius ->
                constraint.value?.let { listOf(Same(radius, constant(numbers.length(it)))) }
            }
            Constraint.Kind.ARC_ANGLE -> arcAngle(constraint)
            Constraint.Kind.HORIZONTAL_DISTANCE -> anchors(members)?.let { (a, b) -> along(a.x, b.x, constraint.value) }
            Constraint.Kind.VERTICAL_DISTANCE -> anchors(members)?.let { (a, b) -> along(a.y, b.y, constraint.value) }
            Constraint.Kind.SYMMETRIC -> symmetric(members)
            Constraint.Kind.OFFSET -> if (members.size == 2) offset(members, numbers.length(constraint.value ?: return null)) else null
            else -> if (members.size == 2) between(constraint, first, members[1]) else null
        }
    }

    /** A line, or two points, level or upright as [kind] says. */
    private fun straight(kind: Constraint.Kind, members: List<Constraint.Member>): List<Relation>? {
        val ends = if (members.size == 1) whole(members[0])?.line?.let { it.start to it.end } else anchors(members)
        return ends?.let { (a, b) -> listOf(if (kind == Constraint.Kind.HORIZONTAL) Same(a.y, b.y) else Same(a.x, b.x)) }
    }

    private fun symmetric(members: List<Constraint.Member>): List<Relation>? = anchors(members.dropLast(1))?.let { (a, b) ->
        whole(members.last())?.line?.let { axis -> listOf(Perpendicular(LineAt(a, b), axis), MiddleOnLine(a, b, axis)) }
    }

    private fun anchors(members: List<Constraint.Member>): Pair<PointAt, PointAt>? {
        if (members.size != 2) return null
        return (anchor(members[0]) ?: return null) to (anchor(members[1]) ?: return null)
    }

    private fun between(constraint: Constraint, first: Constraint.Member, second: Constraint.Member): List<Relation>? {
        val lines = whole(first)?.line?.let { a -> whole(second)?.line?.let { b -> a to b } }
        return when (constraint.kind) {
            Constraint.Kind.PARALLEL -> lines?.let { (a, b) -> listOf(Parallel(a, b)) }
            Constraint.Kind.PERPENDICULAR -> lines?.let { (a, b) -> listOf(Perpendicular(a, b)) }
            Constraint.Kind.EQUAL_LENGTH -> lines?.let { (a, b) -> listOf(EquallyLong(a, b)) }
            Constraint.Kind.COLLINEAR -> lines?.let { (a, b) -> listOf(OnLine(b.start, a), OnLine(b.end, a)) }
            Constraint.Kind.ANGULAR_DIMENSION -> lines?.let { (a, b) -> corner(constraint, a, b) }
            Constraint.Kind.COINCIDENT, Constraint.Kind.MIDPOINT, Constraint.Kind.POINT_ON_LINE -> anchor(first)?.let { point ->
                placed(constraint.kind, point, second)
            }
            else -> whole(first)?.let { a -> whole(second)?.let { b -> round(constraint.kind, a, b) } }
        }
    }

    /** The first of [members] so [far] off the second, on the side where it is now. */
    private fun offset(members: List<Constraint.Member>, far: Double): List<Relation>? {
        val (copy, from) = members.map { whole(it) ?: return null }
        if (copy.line != null && from.line != null) return gaps.of(from, copy, far)
        val (round, source) = (copy.circle ?: return null) to (from.circle ?: return null)
        val smooth = if (copy is ArcBody && from is ArcBody) contacts.smoothEnds(from.held.id) else emptyMap()
        // Beside a line, its end is as far out already.
        val isLed = smooth.values.any { bodies[it]?.line != null }
        val by = if (system[round.radius] >= system[source.radius]) far else -far
        val wider = if (isLed) emptyList() else listOf(Apart(source.radius, round.radius, constant(by)))
        return same(round.center, source.center) + wider + smooth.keys.map { sameWay(it, copy as ArcBody, from as ArcBody) }
    }

    /**
     * Where [from] runs smoothly on at its [end], its [copy] ends the same way out from their centre. That the end is on both copies there
     * says the same, but hardly changes where it is moved along them, so that nothing leads to the solution.
     */
    private fun sameWay(end: Constraint.Anchor, copy: ArcBody, from: ArcBody): Relation {
        val angle = if (end == Constraint.Anchor.START) from.startAngle else from.endAngle
        fun off(other: Int) = (system[other] - system[angle]).turned()
        val own = listOf(copy.startAngle, copy.endAngle).minBy { abs(off(it)) }
        return Apart(angle, own, constant(system[own] - system[angle] - off(own)))
    }

    private fun corner(constraint: Constraint, a: LineAt, b: LineAt): List<Relation>? =
        constraint.value?.takeIf { !a.isPoint && !b.isPoint }?.let { listOf(Turned(a, b, constant(turnFor(a, b, it)))) }

    /** Where [point] is to be on the item of [other]. */
    private fun placed(kind: Constraint.Kind, point: PointAt, other: Constraint.Member): List<Relation>? = when (kind) {
        Constraint.Kind.COINCIDENT -> anchor(other)?.let { same(point, it) }
        Constraint.Kind.MIDPOINT -> whole(other)?.line?.let { listOf(Between(point, it.start, it.end), OnLine(point, it)) }
        else -> whole(other)?.let { on ->
            val relation = on.line?.let { OnLine(point, it) } ?: on.circle?.let { Distance(point, it.center, it.radius) }
                ?: on.ellipse?.let { OnEllipse(point, it) }
            relation?.let(::listOf)
        }
    }

    /** What constraints that are about something round say. */
    private fun round(kind: Constraint.Kind, a: Body, b: Body): List<Relation>? = when (kind) {
        Constraint.Kind.CONCENTRIC -> a.center?.let { center -> b.center?.let { same(center, it) } }
        Constraint.Kind.EQUAL_RADIUS -> a.circle?.let { circle -> b.circle?.let { listOf(Same(circle.radius, it.radius)) } }
        Constraint.Kind.TANGENT -> tangent(a, b)?.let(::listOf)
        else -> null
    }

    private val Body.center get() = circle?.center ?: ellipse?.center

    private fun same(a: PointAt, b: PointAt) = listOf(Same(a.x, b.x), Same(a.y, b.y))

    private val LineAt.isPoint get() = numbers.distance(start, end) < NOTHING

    private fun tangent(first: Body, second: Body): Relation? {
        touchingAtEnd(first, second)?.let { return it }
        val line = first.line ?: second.line
        val other = if (first.line != null) second else first
        val circle = other.circle
        return when {
            line == null -> first.circle?.let { a -> second.circle?.let { circlesTouch(a, it) } }
            circle == null -> other.ellipse?.let { LineTouchesEllipse(line, it) }
            else -> lineTouches(line, circle)
        }
    }

    /**
     * Two that touch at an end that they share do so where their directions are one there. That they come no nearer to each other than this
     * says the same, but hardly changes where the end is moved along, so that nothing leads to the solution.
     */
    private fun touchingAtEnd(first: Body, second: Body): Relation? {
        val at = contacts.between(first.held.id, second.held.id)?.let(::anchor) ?: return null
        val (a, b) = first.circle?.center to second.circle?.center
        return when {
            a != null && b != null -> if (numbers.distance(a, b) < NOTHING) null else OnLine(at, LineAt(a, b))
            else -> (first.line ?: second.line)?.let { line -> (a ?: b)?.let { Perpendicular(line, LineAt(it, at)) } }
        }
    }

    private fun circlesTouch(a: CircleAt, b: CircleAt) = CirclesTouch(a.center, a.radius, b.center, b.radius, isInside(a, b))

    private fun lineTouches(line: LineAt, circle: CircleAt): Relation {
        val (dx, dy) = system[line.end.x] - system[line.start.x] to system[line.end.y] - system[line.start.y]
        val cross = dx * (system[circle.center.y] - system[line.start.y]) - dy * (system[circle.center.x] - system[line.start.x])
        return LineTouchesCircle(line, circle.center, circle.radius, isRight = cross > 0)
    }

    private fun isInside(a: CircleAt, b: CircleAt) = numbers.distance(a.center, b.center).let {
        it < system[a.radius] ||
            it < system[b.radius]
    }

    private fun fixedLength(constraint: Constraint): List<Relation>? {
        val value = numbers.length(constraint.value ?: return null)
        if (constraint.members.size == 1) {
            val body = whole(constraint.members[0]) as? SegmentBody ?: return null
            val length = constant(value)
            if (constraint.isDriving) body.length = length
            return listOf(Distance(body.line.start, body.line.end, length))
        }
        if (constraint.isGap) return gap(constraint.members, value)
        val (a, b) = anchors(constraint.members) ?: return null
        val straight = orthogonal(constraint.members) ?: return listOf(Distance(a, b, constant(value)))
        val (first, second) = if (straight.isVertical) a.y to b.y else a.x to b.x
        return along(first, second, constraint.value)
    }

    /** [second] by the length [value] after [first], or before it where it is so now. */
    private fun along(first: Int, second: Int, value: Double?): List<Relation>? = value?.let(numbers::length)?.let { long ->
        listOf(Apart(first, second, constant(if (system[second] >= system[first]) long else -long)))
    }

    private fun gap(members: List<Constraint.Member>, value: Double): List<Relation>? {
        val wholes = members.mapNotNull(::whole)
        if (wholes.size == 2) return gaps.of(wholes[0], wholes[1], value)
        return members.firstNotNullOfOrNull(::anchor)?.let { point -> wholes.singleOrNull()?.let { gaps.of(point, it, value) } }
    }

    /** The dimension along one axis whose two ends [members] are. */
    fun orthogonal(members: List<Constraint.Member>): Dimension.Orthogonal? {
        val isWhole = members[0].id == members[1].id &&
            members.mapTo(HashSet()) { it.anchor } == setOf(Constraint.Anchor.START, Constraint.Anchor.END)
        return if (isWhole) (bodies[members[0].id]?.held?.item as? Dimension)?.kind as? Dimension.Orthogonal else null
    }

    private fun arcAngle(constraint: Constraint): List<Relation>? {
        val arc = constraint.members.singleOrNull()?.let { bodies[it.id] } as? ArcBody ?: return null
        val angle = constraint.value?.takeIf { it > 0 && it < Angle.FULL.degrees } ?: return null
        val now = system[arc.endAngle] - system[arc.startAngle]
        return listOf(Apart(arc.startAngle, arc.endAngle, constant(now - (now - Angle(angle).radians).turned())))
    }

    /** By how much the direction of [second] is turned from [first]'s where they make a corner of [degrees], the way nearest to now. */
    private fun turnFor(first: LineAt, second: LineAt, degrees: Double): Double {
        val ends = listOf(first.start, first.end)
        val others = listOf(second.start, second.end)
        val pairs = listOf(0 to 0, 0 to 1, 1 to 0, 1 to 1)
        val (i, j) = pairs.minBy { (i, j) -> numbers.distance(ends[i], others[j]) }
        fun along(line: LineAt) = RealPoint(system[line.end.x] - system[line.start.x], system[line.end.y] - system[line.start.y])
        val (a, b) = along(first) to along(second)
        val now = atan2(a.x * b.y - a.y * b.x, a.x * b.x + a.y * b.y)
        val corner = abs(Angle(degrees).radians.turned())
        val half = (j - i) * PI
        return listOf(corner - half, -corner - half).minBy { abs((now - it).turned()) }
    }

    /** This angle in radians without its full turns. */
    private fun Double.turned(): Double = remainderNearZero(this, 2 * PI)

    fun anchor(member: Constraint.Member): PointAt? = bodies[member.id]?.anchor(member.anchor, member.index)

    private fun whole(member: Constraint.Member): Body? = bodies[member.id]?.takeIf { member.anchor == Constraint.Anchor.WHOLE }

    /** A number that is always [value]. */
    private fun constant(value: Double): Int = system.add(value).also { constants += it }

    private companion object {
        const val NOTHING = 1e-9
    }
}
