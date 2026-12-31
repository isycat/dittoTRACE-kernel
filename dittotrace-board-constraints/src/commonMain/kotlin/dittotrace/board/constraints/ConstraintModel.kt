package dittotrace.board.constraints

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.board.Dimension
import dittotrace.board.Footprint
import dittotrace.board.moved
import dittotrace.drawing.Figure
import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Box
import dittotrace.geometry.Circle
import dittotrace.geometry.Ellipse
import dittotrace.geometry.Line
import dittotrace.geometry.Point
import dittotrace.geometry.Ray
import dittotrace.geometry.RealPoint
import dittotrace.geometry.Segment
import dittotrace.geometry.nearestOnLine
import dittotrace.maths.atan2
import dittotrace.maths.hypot
import dittotrace.maths.remainderNearZero
import dittotrace.maths.rounded
import dittotrace.model.Uuid
import dittotrace.snapping.SnapPlace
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
import dittotrace.solver.Outcome
import dittotrace.solver.Parallel
import dittotrace.solver.Perpendicular
import dittotrace.solver.PointAt
import dittotrace.solver.Relation
import dittotrace.solver.RelationSystem
import dittotrace.solver.Same
import dittotrace.solver.Turned
import kotlin.math.PI
import kotlin.math.abs

/** What is known of constraints that are met together. [freedom] counts the ways in which their items can still go. */
data class ConstraintState(val freedom: Int, val conflicting: List<Uuid> = emptyList(), val redundant: List<Uuid> = emptyList())

/** How it went to move a part of what constraints hold. */
enum class BlockOutcome {
    DONE,
    REFUSED,

    /** No constraint is about what was to move. */
    FREE,
}

/** The items of a [cluster] as numbers and its constraints as relations between them. The items in [fixed] stay where they are. */
internal class ConstraintModel(cluster: Cluster, private val fixed: Set<Uuid> = emptySet()) {
    private val system = RelationSystem()
    private val numbers = Numbers(system, cluster.items.firstNotNullOfOrNull { it.item.anchorPoints().firstOrNull()?.at } ?: Point.ZERO)
    private val bodies = LinkedHashMap<Uuid, Body>()
    private val footprints = ArrayList<MovingFootprint>()

    /** Numbers that no solution changes. */
    private val constants = HashSet<Int>()

    /** The numbers of points that a constraint fixes. */
    private val grounded = HashSet<Int>()

    /** Items whose angle a constraint is about. Where they turn they shall keep their length. */
    private val turned = HashSet<Uuid>()

    /** The driving constraints by the tags of their relations. */
    private val driving = LinkedHashMap<Int, Constraint>()

    /** The constraints that only measure, whose values follow the items. */
    private val measuring = ArrayList<Constraint>()

    /** The constraints that do not fit the items that they name. */
    val unmet = ArrayList<Uuid>()

    /** The tag of relations that must hold for one solution only. */
    private val held = cluster.constraints.size + 1
    private val boundEnds: List<Pair<Constraint.Member, Constraint.Member>>

    private class MovingFootprint(val handle: Int, val footprint: Footprint, val way: PointAt)

    init {
        for (item in cluster.items) Body.of(item, numbers)?.let { bodies[item.id] = it }
        for (body in bodies.values) {
            if (body is EllipseBody) constants += body.fixed
            if (body.isFixed && body.held.footprint == null) constants += body.ownNumbers
        }
        bodies.values.filter { it.held.footprint != null }.groupBy { it.held.handle }.values.forEach(::joinFootprint)
        cluster.constraints.forEachIndexed { i, constraint -> relate(constraint, i + 1) }
        val left = unmet.toSet()
        val met = cluster.constraints.filter { it.id !in left }
        fixUnusedEnds(met)
        boundEnds = met.filter { it.kind == Constraint.Kind.COINCIDENT }.map { it.members[0] to it.members[1] }
        system.free((0 until system.size).filter { it !in constants })
    }

    val isEmpty: Boolean get() = bodies.isEmpty()

    /** The items that are modelled. */
    val ids: Set<Uuid> get() = bodies.keys

    operator fun contains(id: Uuid): Boolean = id in bodies

    private val Body.isFixed get() = held.isLocked || held.id in fixed

    private val Body.ownNumbers: List<Int> get() = points.flatMap { listOf(it.x, it.y) } + listOfNotNull(radius) + when (this) {
        is ArcBody -> listOf(startAngle, endAngle)
        is EllipseBody -> turns
        else -> emptyList()
    }

    /** The items of one footprint move by the same. */
    private fun joinFootprint(parts: List<Body>) {
        parts.mapNotNullTo(constants) { it.radius }
        val points = parts.flatMap { it.points }
        if (parts.any { it.isFixed }) {
            for (point in points) constants += listOf(point.x, point.y)
            return
        }
        val way = system.addPoint(0.0, 0.0)
        for (point in points) {
            for ((number, along) in listOf(point.x to way.x, point.y to way.y)) {
                val first = system.add(system[number])
                constants += first
                system.add(Apart(first, number, along), RelationSystem.STRUCTURE)
            }
        }
        val held = parts.first().held
        footprints += MovingFootprint(held.handle, held.footprint!!, way)
    }

    /** The end of a dimension that no constraint is about stays where it is. */
    private fun fixUnusedEnds(met: List<Constraint>) {
        val used = met.flatMapTo(HashSet()) { constraint -> constraint.members.mapNotNull(::anchor) }
        for (body in bodies.values) {
            if (body !is DimensionBody || body.held.footprint != null) continue
            for (point in body.points) if (point !in used) constants += listOf(point.x, point.y)
        }
    }

    private fun anchor(member: Constraint.Member): PointAt? = bodies[member.id]?.anchor(member.anchor, member.index)

    private fun whole(member: Constraint.Member): Body? = bodies[member.id]?.takeIf { member.anchor == Constraint.Anchor.WHOLE }

    /** A number that is always [value]. */
    private fun constant(value: Double): Int = system.add(value).also { constants += it }

    private fun relate(constraint: Constraint, tag: Int) {
        val relations = relationsOf(constraint)
        if (relations == null) {
            unmet += constraint.id
            return
        }
        if (constraint.kind == Constraint.Kind.FIXED_POSITION) {
            val at = anchor(constraint.members[0])!!
            grounded += listOf(at.x, at.y)
            constants += grounded
        } else if (constraint.isDriving) {
            for (relation in relations) system.add(relation, tag)
            driving[tag] = constraint
        } else if (constraint.value != null) {
            measuring += constraint
        }
        val isAboutAngle = when (constraint.kind) {
            Constraint.Kind.HORIZONTAL, Constraint.Kind.VERTICAL -> constraint.members.size == 1
            Constraint.Kind.PARALLEL, Constraint.Kind.PERPENDICULAR, Constraint.Kind.COLLINEAR -> true
            Constraint.Kind.ANGULAR_DIMENSION, Constraint.Kind.ARC_ANGLE -> true
            else -> false
        }
        if (isAboutAngle) constraint.members.mapTo(turned) { it.id }
    }

    /** What [constraint] says, null where it does not fit its items. */
    private fun relationsOf(constraint: Constraint): List<Relation>? {
        val members = constraint.members
        val first = members.firstOrNull() ?: return null
        return when (constraint.kind) {
            Constraint.Kind.HORIZONTAL, Constraint.Kind.VERTICAL -> {
                val (a, b) = when (members.size) {
                    1 -> whole(first)?.line?.let { it.start to it.end }
                    2 -> anchors(members)
                    else -> null
                } ?: return null
                listOf(if (constraint.kind == Constraint.Kind.HORIZONTAL) Same(a.y, b.y) else Same(a.x, b.x))
            }
            Constraint.Kind.FIXED_POSITION -> if (members.size == 1 && anchor(first) != null) emptyList() else null
            Constraint.Kind.FIXED_LENGTH -> fixedLength(constraint)
            Constraint.Kind.FIXED_RADIUS -> {
                val radius = whole(first)?.circle?.radius
                if (members.size == 1 && radius != null && constraint.value != null) {
                    listOf(Same(radius, constant(numbers.length(constraint.value!!))))
                } else {
                    null
                }
            }
            Constraint.Kind.ARC_ANGLE -> arcAngle(constraint)
            Constraint.Kind.SYMMETRIC -> {
                if (members.size != 3) return null
                val (a, b) = anchors(members.dropLast(1)) ?: return null
                val axis = whole(members[2])?.line ?: return null
                listOf(Perpendicular(LineAt(a, b), axis), MiddleOnLine(a, b, axis))
            }
            else -> if (members.size == 2) between(constraint, first, members[1]) else null
        }
    }

    private fun anchors(members: List<Constraint.Member>): Pair<PointAt, PointAt>? {
        if (members.size != 2) return null
        return (anchor(members[0]) ?: return null) to (anchor(members[1]) ?: return null)
    }

    private fun between(constraint: Constraint, first: Constraint.Member, second: Constraint.Member): List<Relation>? {
        fun lines() = whole(first)?.line?.let { a -> whole(second)?.line?.let { b -> a to b } }
        fun centerOf(body: Body?) = body?.circle?.center ?: body?.ellipse?.center
        fun same(a: PointAt, b: PointAt) = listOf(Same(a.x, b.x), Same(a.y, b.y))
        return when (constraint.kind) {
            Constraint.Kind.COINCIDENT -> anchors(constraint.members)?.let { (a, b) -> same(a, b) }
            Constraint.Kind.PARALLEL -> lines()?.let { (a, b) -> listOf(Parallel(a, b)) }
            Constraint.Kind.PERPENDICULAR -> lines()?.let { (a, b) -> listOf(Perpendicular(a, b)) }
            Constraint.Kind.EQUAL_LENGTH -> lines()?.let { (a, b) -> listOf(EquallyLong(a, b)) }
            Constraint.Kind.COLLINEAR -> lines()?.let { (a, b) -> listOf(OnLine(b.start, a), OnLine(b.end, a)) }
            Constraint.Kind.MIDPOINT -> {
                val point = anchor(first) ?: return null
                whole(second)?.line?.let { listOf(Between(point, it.start, it.end), OnLine(point, it)) }
            }
            Constraint.Kind.POINT_ON_LINE -> {
                val point = anchor(first) ?: return null
                val on = whole(second) ?: return null
                val relation = on.line?.let { OnLine(point, it) } ?: on.circle?.let { Distance(point, it.center, it.radius) }
                    ?: on.ellipse?.let { OnEllipse(point, it) }
                relation?.let(::listOf)
            }
            Constraint.Kind.CONCENTRIC -> {
                val a = centerOf(whole(first)) ?: return null
                centerOf(whole(second))?.let { same(a, it) }
            }
            Constraint.Kind.EQUAL_RADIUS -> {
                val a = whole(first)?.circle ?: return null
                whole(second)?.circle?.let { listOf(Same(a.radius, it.radius)) }
            }
            Constraint.Kind.ANGULAR_DIMENSION -> {
                val (a, b) = lines()?.takeIf { (a, b) -> !a.isPoint && !b.isPoint } ?: return null
                constraint.value?.let { listOf(Turned(a, b, constant(turnFor(a, b, it)))) }
            }
            Constraint.Kind.TANGENT -> tangent(whole(first) ?: return null, whole(second) ?: return null)?.let(::listOf)
            else -> null
        }
    }

    private val LineAt.isPoint get() = numbers.distance(start, end) < NOTHING

    private fun tangent(first: Body, second: Body): Relation? {
        val line = first.line ?: second.line
        if (line == null) {
            val a = first.circle ?: return null
            return second.circle?.let { CirclesTouch(a.center, a.radius, it.center, it.radius, isInside(a, it)) }
        }
        val other = if (first.line != null) second else first
        val circle = other.circle ?: return other.ellipse?.let { LineTouchesEllipse(line, it) }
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
        val (a, b) = anchors(constraint.members) ?: return null
        val straight = orthogonal(constraint.members) ?: return listOf(Distance(a, b, constant(value)))
        val (first, second) = if (straight.isVertical) a.y to b.y else a.x to b.x
        return listOf(Apart(first, second, constant(if (system[second] >= system[first]) value else -value)))
    }

    /** The dimension along one axis whose two ends [members] are. */
    private fun orthogonal(members: List<Constraint.Member>): Dimension.Orthogonal? {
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

    fun snapshot(): DoubleArray = system.snapshot()

    fun restore(snapshot: DoubleArray) = system.restore(snapshot)

    fun positionOf(member: Constraint.Member): Point? = anchor(member)?.let(numbers::pointAt)

    /** Solves the system with what [addWishes] adds to it for this once. */
    private inline fun solve(addWishes: () -> Unit): Boolean {
        val size = system.size
        addWishes()
        val outcome = system.solve()
        val isSolved = (outcome != Outcome.FAILED && system.isFinite()) || isMet()
        system.remove(RelationSystem.WISH)
        system.remove(held)
        system.shrink(size)
        return isSolved
    }

    /** Whether all constraints hold as things are. */
    fun isMet(): Boolean = system.isFinite() && (system.error(RelationSystem.STRUCTURE) ?: 0.0) <= NEAR && broken().isEmpty()

    private fun broken(): List<Int> = driving.keys.filter { tag -> system.error(tag).let { it != null && !(it <= NEAR) } }

    /** Leaves out the constraints that do not hold as things are. Returns whether there were any. */
    fun dropBroken(): Boolean {
        val broken = broken()
        for (tag in broken) {
            system.remove(tag)
            driving -= tag
        }
        return broken.isNotEmpty()
    }

    /** Whether all constraints would still hold with everything on whole nanometres. */
    fun isMetWhenRounded(): Boolean {
        val exact = snapshot()
        for (body in bodies.values) {
            for (point in body.points) {
                val rounded = numbers.pointAt(point)
                system[point.x] = numbers.x(rounded.x)
                system[point.y] = numbers.y(rounded.y)
            }
            body.radius?.let { system[it] = numbers.length(numbers.lengthAt(it).rounded().toDouble()) }
        }
        return isMet().also { restore(exact) }
    }

    /** Wishes that [number] were [value], as it is now. */
    private fun wish(number: Int, value: Double = system[number], weight: Double = 1.0, tag: Int = RelationSystem.WISH) =
        system.add(Same(number, system.add(value)), tag, weight)

    private fun wish(point: PointAt, weight: Double = 1.0) {
        wish(point.x, weight = weight)
        wish(point.y, weight = weight)
    }

    private fun wish(point: PointAt, at: Point) {
        wish(point.x, numbers.x(at.x))
        wish(point.y, numbers.y(at.y))
    }

    private fun wishToStay(body: Body) {
        body.leading.forEach { wish(it, STAY) }
        body.radius?.let { wish(it, weight = STAY) }
    }

    private fun wishOthersToStay(edited: Set<Uuid>) {
        for (body in bodies.values) if (body.held.id !in edited && !body.held.isLocked) wishToStay(body)
    }

    private fun wishCornersToStay(ids: Set<Uuid>) {
        for (id in ids) (bodies[id] as? PolygonBody)?.takeIf { !it.held.isLocked }?.let(::wishToStay)
    }

    private fun wishSizesToStay(tag: Int) {
        for (id in turned) {
            val body = bodies[id]?.takeIf { !it.held.isLocked } ?: continue
            if (body is SegmentBody) {
                val (start, end) = body.points
                system.add(Distance(start, end, system.add(numbers.distance(start, end))), tag)
            } else if (body is ArcBody) {
                wish(body.radius, tag = tag)
            }
        }
    }

    /** Wishes that the [points] kept their places beside each other. */
    private fun wishToGoTogether(points: List<PointAt>) {
        val first = points.first()
        for (point in points.drop(1)) {
            system.add(Apart(first.x, point.x, system.add(system[point.x] - system[first.x])), RelationSystem.WISH)
            system.add(Apart(first.y, point.y, system.add(system[point.y] - system[first.y])), RelationSystem.WISH)
        }
    }

    /** Meets the constraints where they do not hold. If [isSteady], what they turn keeps its length. */
    fun settle(isSteady: Boolean): Boolean = solve {
        if (isSteady) wishSizesToStay(held)
        wishOthersToStay(emptySet())
    }

    /** Lets the rest follow the circle, arc or ellipse [id], which was given another radius. */
    fun followRadius(id: Uuid): Boolean = solve {
        for (body in bodies.values) {
            val radius = body.radius ?: continue
            if (body.held.id == id) {
                wish(radius, tag = held)
                wish(body.points[0])
            } else {
                wish(radius)
            }
        }
        wishOthersToStay(setOf(id))
        wishCornersToStay(setOf(id))
    }

    /**
     * Brings [dragged] as near to [to] as the constraints let it, and the item of [together] to its point too. The items in [edited]
     * need not stay. If [isSteady], what turns keeps its length, and with [keepsShape] the dragged item only moves.
     */
    fun drag(
        dragged: Constraint.Member,
        to: Point,
        isSteady: Boolean = false,
        edited: Set<Uuid> = emptySet(),
        together: Pair<Constraint.Member, Point>? = null,
        keepsShape: Boolean = false,
    ): Boolean {
        val at = anchor(dragged) ?: return false
        val body = bodies.getValue(dragged.id)
        val second = together?.takeIf { anchor(it.first) != null }
        return solve {
            val target = if (isSteady) RealPoint(numbers.x(to.x), numbers.y(to.y)) else reachable(body, dragged, to)
            wish(at.x, target.x)
            wish(at.y, target.y)
            if (second != null) wish(anchor(second.first)!!, second.second)
            if (isSteady) {
                wishSizesToStay(RelationSystem.WISH)
                if (keepsShape && body.held.item is BoardShape && !body.held.isLocked) {
                    wishToGoTogether(body.points)
                    body.radius?.let { wish(it) }
                }
            } else {
                val free = second?.first?.let(::anchor)
                body.others(dragged).forEach { if (it != free) wish(it) }
                if (body.keepsRadius(dragged)) wish(body.radius!!)
            }
            val changed = edited + dragged.id + listOfNotNull(second?.first?.id)
            wishOthersToStay(changed)
            wishCornersToStay(if (isSteady) changed else changed - dragged.id)
        }
    }

    /** The point nearest to [to] that the end of an arc or of a line of fixed length can get to by itself. */
    private fun reachable(body: Body, dragged: Constraint.Member, to: Point): RealPoint {
        val target = RealPoint(numbers.x(to.x), numbers.y(to.y))
        val isEnd = dragged.anchor == Constraint.Anchor.START || dragged.anchor == Constraint.Anchor.END
        val (from, length) = when {
            !isEnd -> null
            body is ArcBody -> body.center to body.radius
            body is SegmentBody -> body.length?.let { body.opposite(dragged.anchor)!! to it }
            else -> null
        } ?: return target
        val (dx, dy) = target.x - system[from.x] to target.y - system[from.y]
        val distance = hypot(dx, dy)
        if (distance <= NOTHING || (body is SegmentBody && system[length] <= NOTHING)) return target
        return RealPoint(system[from.x] + dx * system[length] / distance, system[from.y] + dy * system[length] / distance)
    }

    /** Whether the items [ids] are all there are, and free to go anywhere together. */
    fun isFreeWith(ids: Set<Uuid>): Boolean = bodies.values.all { it.held.id in ids && !it.held.isLocked }

    private fun pointsOf(ids: Set<Uuid>): List<PointAt> = ids.flatMap { bodies[it]?.points.orEmpty() }

    /** Moves the items [ids] by exactly [way] as a whole, with the rest following; false where the constraints do not let them. */
    fun move(ids: Set<Uuid>, way: Point): Boolean {
        val points = pointsOf(ids)
        if (points.isEmpty()) return false
        if (way != Point.ZERO && points.any { it.x in constants || it.y in constants }) return false
        for (point in points) {
            system[point.x] += numbers.length(way.x.toDouble())
            system[point.y] += numbers.length(way.y.toDouble())
        }
        if (isFreeWith(ids)) return true
        val targets = points.map(numbers::pointAt)
        val isSolved = solve {
            points.forEach { wish(it) }
            for (id in ids) bodies[id]?.radius?.let { wish(it) }
            wishOthersToStay(ids)
        }
        return isSolved && points.map(numbers::pointAt) == targets && isMetWhenRounded()
    }

    /** Brings each of [pins] to its point and the items [ids] along by [way], all of them exactly, with the rest following. */
    fun moveBlock(pins: List<Pair<Constraint.Member, Point>>, ids: Set<Uuid>, way: Point): BlockOutcome {
        val carried = pointsOf(ids)
        if (way != Point.ZERO && carried.any { it.x in grounded || it.y in grounded }) return BlockOutcome.REFUSED
        val across = LinkedHashMap<Int, Int>()
        val down = LinkedHashMap<Int, Int>()
        for (point in carried) {
            across[point.x] = numbers.xAt(point.x) + way.x
            down[point.y] = numbers.yAt(point.y) + way.y
        }
        var isGrounded = false
        for ((member, target) in pins) {
            val at = anchor(member) ?: continue
            if (at.x in grounded) isGrounded = true else across[at.x] = target.x
            if (at.y in grounded) isGrounded = true else down[at.y] = target.y
        }
        if (across.isEmpty() && down.isEmpty() && !isGrounded) return BlockOutcome.FREE
        for ((number, x) in across) system[number] = numbers.x(x)
        for ((number, y) in down) system[number] = numbers.y(y)
        val told = across.keys + down.keys
        val isSolved = solve {
            told.forEach { wish(it) }
            for (body in bodies.values) if (!body.held.isLocked) wishUntoldToStay(body, told)
        }
        val isExact = across.all { (number, x) -> numbers.xAt(number) == x } && down.all { (number, y) -> numbers.yAt(number) == y }
        return if (isSolved && isExact) BlockOutcome.DONE else BlockOutcome.REFUSED
    }

    /** Brings [dragged] into all of [places] at once, as near to [from] as that lets it. */
    fun snap(dragged: Constraint.Member, places: List<SnapPlace>, from: Point): Boolean {
        val at = anchor(dragged) ?: return false
        return snap(at, from) {
            for (place in places) wish(at, place, Point.ZERO, from)
            val body = bodies.getValue(dragged.id)
            body.others(dragged).forEach { wish(it) }
            if (body.keepsRadius(dragged)) wish(body.radius!!)
            wishOthersToStay(setOf(dragged.id))
        }
    }

    /**
     * Moves the items [ids] as a whole so that what was at [grip] gets into all of [places] at once, as near to [from] as that lets it.
     * Returns where it got to, or null where the constraints do not let them.
     */
    fun snapWhole(ids: Set<Uuid>, grip: Point, places: List<SnapPlace>, from: Point): Point? {
        val points = pointsOf(ids)
        val leader = points.firstOrNull() ?: return null
        val before = points.map(numbers::pointAt)
        val shift = before.first() - grip
        val isSolved = snap(leader, from + shift) {
            wishToGoTogether(points)
            for (place in places) wish(leader, place, shift, from)
            for (id in ids) bodies[id]?.radius?.let { wish(it) }
            wishOthersToStay(ids)
        }
        val at = numbers.pointAt(leader) - shift
        val isWhole = points.indices.all { numbers.pointAt(points[it]) == before[it] + (at - grip) }
        return at.takeIf { isSolved && isWhole && isMetWhenRounded() }
    }

    /** Meets the wishes as near to [from] as it can. Being drawn there keeps [at] a little off, so it is then let go. */
    private inline fun snap(at: PointAt, from: Point, addWishes: () -> Unit): Boolean {
        val isDrawn = solve {
            addWishes()
            wish(at.x, numbers.x(from.x), SNAPPED_FROM)
            wish(at.y, numbers.y(from.y), SNAPPED_FROM)
        }
        return isDrawn && solve(addWishes)
    }

    /** Wishes that [at], less [shift], were in [place]. */
    private fun wish(at: PointAt, place: SnapPlace, shift: Point, from: Point) {
        fun line(through: RealPoint, direction: RealPoint) {
            val start = through + shift.toReal()
            val end = start + direction * (SNAP_LINE / direction.length)
            system.add(OnLine(at, LineAt(numbers.add(start.rounded()), numbers.add(end.rounded()))), RelationSystem.WISH)
        }

        fun line(segment: Segment) = line(segment.a.toReal(), (segment.b - segment.a).toReal())

        fun circle(center: Point, radius: Double) =
            system.add(Distance(at, numbers.add(center + shift), numbers.addLength(radius)), RelationSystem.WISH)
        when (place) {
            is SnapPlace.At -> wish(at, place.point + shift)
            is SnapPlace.AtX -> wish(at.x, numbers.x(place.x + shift.x))
            is SnapPlace.AtY -> wish(at.y, numbers.y(place.y + shift.y))
            is SnapPlace.Along -> line(place.through.toReal(), place.direction)
            is SnapPlace.On -> when (val curve = place.curve) {
                is Segment -> line(curve)
                is Line -> line(curve.through)
                is Ray -> line(curve.segment)
                is Circle -> circle(curve.center, curve.radius.toDouble())
                is Arc -> circle(curve.center, curve.radius)
                is Ellipse, is Box -> wish(at, curve.nearestOnLine(from) + shift)
            }
        }
    }

    private fun wishUntoldToStay(body: Body, told: Set<Int>) {
        val own = body.points.flatMap { listOf(it.x, it.y) }
        for (number in own) if (number !in told) wish(number, weight = STAY)
        body.radius?.let { radius -> wish(radius, weight = if (own.any { it in told }) 1.0 else STAY) }
    }

    /** Puts the ends of dimensions to what they are bound to, where nothing holds them elsewhere. */
    fun bringDimensions() {
        fun isFreeDimension(member: Constraint.Member) = bodies.getValue(member.id).let { body ->
            body is DimensionBody && !body.held.isLocked && anchor(member)!!.x !in grounded
        }
        val open = boundEnds.toMutableList()
        val brought = HashSet<PointAt>()
        fun bring(from: Constraint.Member, to: Constraint.Member): Boolean {
            val (source, target) = anchor(from)!! to anchor(to)!!
            if (!isFreeDimension(to) || target in brought || (isFreeDimension(from) && source !in brought)) return false
            system[target.x] = system[source.x]
            system[target.y] = system[source.y]
            return brought.add(target)
        }
        do {
            val done = open.filter { (a, b) -> bring(a, b) || bring(b, a) }
            open -= done.toSet()
        } while (done.isNotEmpty())
    }

    /** This board with its items as the numbers have them now. The ids of those that changed are added to [changed]. */
    fun appliedTo(board: Board, changed: MutableCollection<Uuid>? = null): Board = board.edited {
        for (moving in footprints) {
            val way = Point(numbers.lengthAt(moving.way.x).rounded(), numbers.lengthAt(moving.way.y).rounded())
            val now = get(moving.handle) as Footprint
            val left = moving.footprint.at + way - now.at
            if (left == Point.ZERO) continue
            set(moving.handle, now.moved(left))
            changed?.add(now.id)
        }
        for (body in bodies.values) {
            if (body.held.footprint != null) continue
            val item = body.update(numbers) ?: continue
            set(body.held.handle, item)
            changed?.add(item.id)
        }
    }

    /** The constraints that only measure whose value is no longer the one of the items, with that. */
    fun measured(): List<Constraint> = measuring.mapNotNull { constraint ->
        val value = measure(constraint) ?: return@mapNotNull null
        val accuracy = if (constraint.kind.hasAngle) NEAR_ANGLE else 1.0
        if (abs(value - constraint.value!!) <= accuracy) null else constraint.copy(value = value)
    }

    private fun measure(constraint: Constraint): Double? {
        fun figure(member: Constraint.Member) = (bodies.getValue(member.id).item as? BoardShape)?.figure
        fun line(member: Constraint.Member) = (figure(member) as Figure.Segment).let { Segment(it.start, it.end) }
        val members = constraint.members
        return when (constraint.kind) {
            Constraint.Kind.FIXED_LENGTH -> {
                val way = if (members.size == 1) {
                    line(members[0]).run { b - a }
                } else {
                    positionOf(members[1])!! - positionOf(members[0])!!
                }
                val straight = if (members.size == 2) orthogonal(members) else null
                when (straight?.isVertical) {
                    true -> abs(way.y).toDouble()
                    false -> abs(way.x).toDouble()
                    null -> way.toReal().length
                }
            }
            Constraint.Kind.FIXED_RADIUS -> when (val figure = figure(members[0])) {
                is Figure.Circle -> figure.radius.toDouble()
                is Figure.Arc -> figure.radius.toDouble()
                else -> null
            }
            Constraint.Kind.ANGULAR_DIMENSION -> cornerAngle(line(members[0]), line(members[1]))
            Constraint.Kind.ARC_ANGLE -> (figure(members[0]) as Figure.Arc).sweep.degrees
            else -> null
        }
    }

    /** What the constraints leave open and which of them cannot all hold. */
    fun state(): ConstraintState {
        val found = system.diagnose()
        fun ids(tags: Iterable<Int>) = tags.mapNotNull { driving[it]?.id }
        val conflicting = LinkedHashSet(ids(found.conflicting.sorted()))
        conflicting += ids(broken())
        val collapsed = bodies.values.filter { it is SegmentBody && it.isCollapsed() }.mapTo(HashSet()) { it.held.id }
        if (collapsed.isNotEmpty()) {
            val all = driving.values
            conflicting += all.filter { constraint -> constraint.members.any { it.id in collapsed } }.ifEmpty { all }.map { it.id }
        }
        return ConstraintState(found.freedom, conflicting.toList(), ids(found.redundant.sorted()))
    }

    /** Whether the solution makes a line of some length nothing, which means that the constraints cannot hold. */
    private fun SegmentBody.isCollapsed(): Boolean {
        val length = numbers.distance(points[0], points[1]) * Numbers.UNIT
        val before = ((item as BoardShape).figure as Figure.Segment).run { (end - start).toReal().length }
        return before > Body.LEAST && length < Body.LEAST
    }

    private companion object {
        /** A constraint holds where its error is no larger. */
        const val NEAR = 1e-3

        /** How much smaller the wish is that what nobody touched stays where it is. */
        const val STAY = 1e-4

        /** The weight of the wish to stay near the point that is snapped from. */
        const val SNAPPED_FROM = 1e-2
        const val SNAP_LINE = 1_000_000.0
        const val NOTHING = 1e-9
        const val NEAR_ANGLE = 1e-3
    }
}
