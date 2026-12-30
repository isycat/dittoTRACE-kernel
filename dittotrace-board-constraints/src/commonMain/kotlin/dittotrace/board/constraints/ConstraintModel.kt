package dittotrace.board.constraints

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.board.Footprint
import dittotrace.board.moved
import dittotrace.drawing.Figure
import dittotrace.geometry.Arc
import dittotrace.geometry.Circle
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.toReal
import dittotrace.maths.rounded
import dittotrace.model.Uuid
import dittotrace.solver.Apart
import dittotrace.solver.Outcome
import dittotrace.solver.PointAt
import dittotrace.solver.RelationSystem
import dittotrace.solver.addPoint
import dittotrace.solver.error
import dittotrace.solver.isFinite
import dittotrace.solver.restore
import dittotrace.solver.snapshot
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
    val system = RelationSystem()
    val numbers = Numbers(system, cluster.items.firstNotNullOfOrNull { it.item.anchorPoints().firstOrNull()?.at } ?: Point.ZERO)
    val bodies = LinkedHashMap<Uuid, Body>()
    private val footprints = ArrayList<MovingFootprint>()

    /** Numbers that no solution changes. */
    val constants = HashSet<Int>()

    /** The numbers of points that a constraint fixes. */
    val grounded = HashSet<Int>()

    /** Items whose angle a constraint is about. Where they turn they shall keep their length. */
    private val turned = HashSet<Uuid>()

    /** The driving constraints by the tags of their relations. */
    private val driving = LinkedHashMap<Int, Constraint>()

    /** The constraints that only measure, whose values follow the items. */
    private val measuring = ArrayList<Constraint>()

    /** The constraints that do not fit the items that they name. */
    val unmet = ArrayList<Uuid>()
    val wishes = Wishes(bodies, numbers, turned)
    private val relations = ConstraintRelations(bodies, numbers, constants, Contacts(cluster.constraints))

    /** The tag of relations that must hold for one solution only. */
    val held = cluster.constraints.size + 1
    val boundEnds: List<Pair<Constraint.Member, Constraint.Member>>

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

    fun anchor(member: Constraint.Member): PointAt? = relations.anchor(member)

    private fun relate(constraint: Constraint, tag: Int) {
        val relations = relations.of(constraint)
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

    fun snapshot(): DoubleArray = system.snapshot()

    fun restore(snapshot: DoubleArray) = system.restore(snapshot)

    /** Solves the system with what [addWishes] adds to it for this once. */
    inline fun solve(addWishes: Wishes.() -> Unit): Boolean {
        val size = system.size
        wishes.addWishes()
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
        val value = constraint.takeUnless { it.isGap }?.let(::measure) ?: return@mapNotNull null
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
                val straight = if (members.size == 2) relations.orthogonal(members) else null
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
            Constraint.Kind.HORIZONTAL_DISTANCE -> abs((positionOf(members[1])!! - positionOf(members[0])!!).x).toDouble()
            Constraint.Kind.VERTICAL_DISTANCE -> abs((positionOf(members[1])!! - positionOf(members[0])!!).y).toDouble()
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

        const val NEAR_ANGLE = 1e-3
    }
}

internal fun ConstraintModel.positionOf(member: Constraint.Member): Point? = anchor(member)?.let(numbers::pointAt)

/** Whether all constraints would still hold with everything on whole nanometres. */
internal fun ConstraintModel.isMetWhenRounded(): Boolean {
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
