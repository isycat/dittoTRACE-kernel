package dittotrace.board.constraints

import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.geometry.Point
import dittotrace.geometry.RealPoint
import dittotrace.maths.hypot
import dittotrace.model.Uuid
import dittotrace.snapping.SnapPlace
import dittotrace.solver.PointAt
import dittotrace.solver.RelationSystem

/** Meets the constraints where they do not hold. If [isSteady], what they turn keeps its length. */
internal fun ConstraintModel.settle(isSteady: Boolean): Boolean = solve {
    if (isSteady) wishSizesToStay(held)
    wishOthersToStay(emptySet())
}

/** Lets the rest follow the circle, arc or ellipse [id], which was given another radius. */
internal fun ConstraintModel.followRadius(id: Uuid): Boolean = solve {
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
 * need not stay. If [isSteady], what turns keeps its length, and with [keepsShape] the dragged item only moves. If it [leads], the rest
 * of the dragged item gives way before the place itself does.
 */
internal fun ConstraintModel.drag(
    dragged: Constraint.Member,
    to: Point,
    isSteady: Boolean = false,
    edited: Set<Uuid> = emptySet(),
    together: Pair<Constraint.Member, Point>? = null,
    keepsShape: Boolean = false,
    leads: Boolean = false,
): Boolean {
    val at = anchor(dragged) ?: return false
    val body = bodies.getValue(dragged.id)
    val second = together?.takeIf { anchor(it.first) != null }
    return solve {
        val target = if (isSteady || leads) RealPoint(numbers.x(to.x), numbers.y(to.y)) else reachable(body, dragged, to)
        wish(at.x, target.x)
        wish(at.y, target.y)
        if (second != null) wish(anchor(second.first)!!, second.second)
        if (isSteady) {
            wishSizesToStay(RelationSystem.WISH)
            if (keepsShape) wishToKeepShape(body)
        } else {
            val free = second?.first?.let(::anchor)
            val weight = if (leads) Wishes.STAY else 1.0
            body.others(dragged).forEach { if (it != free) wish(it, weight) }
            if (body.keepsRadius(dragged)) wish(body.radius!!, weight = weight)
        }
        val changed = edited + dragged.id + listOfNotNull(second?.first?.id)
        wishOthersToStay(changed)
        wishCornersToStay(if (isSteady) changed else changed - dragged.id)
    }
}

private fun Wishes.wishToKeepShape(body: Body) {
    if (body.held.item !is BoardShape || body.held.isLocked) return
    wishToGoTogether(body.points)
    body.radius?.let { wish(it) }
}

/** The point nearest to [to] that the end of an arc or of a line of fixed length can get to by itself. */
private fun ConstraintModel.reachable(body: Body, dragged: Constraint.Member, to: Point): RealPoint {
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
internal fun ConstraintModel.isFreeWith(ids: Set<Uuid>): Boolean = bodies.values.all { it.held.id in ids && !it.held.isLocked }

private fun ConstraintModel.pointsOf(ids: Set<Uuid>): List<PointAt> = ids.flatMap { bodies[it]?.points.orEmpty() }

/** Moves the items [ids] by exactly [way] as a whole, with the rest following; false where the constraints do not let them. */
internal fun ConstraintModel.move(ids: Set<Uuid>, way: Point): Boolean {
    val points = pointsOf(ids)
    val isHeld = way != Point.ZERO && points.any { it.x in constants || it.y in constants }
    if (points.isEmpty() || isHeld) return false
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
internal fun ConstraintModel.moveBlock(pins: List<Pair<Constraint.Member, Point>>, ids: Set<Uuid>, way: Point): BlockOutcome {
    val carried = pointsOf(ids)
    if (way != Point.ZERO && carried.any { it.x in grounded || it.y in grounded }) return BlockOutcome.REFUSED
    val across = LinkedHashMap<Int, Int>()
    val down = LinkedHashMap<Int, Int>()
    for (point in carried) {
        across[point.x] = numbers.xAt(point.x) + way.x
        down[point.y] = numbers.yAt(point.y) + way.y
    }
    val pinned = pins.mapNotNull { (member, target) -> anchor(member)?.let { it to target } }
    for ((at, target) in pinned) {
        if (at.x !in grounded) across[at.x] = target.x
        if (at.y !in grounded) down[at.y] = target.y
    }
    if (carried.isEmpty() && pinned.isEmpty()) return BlockOutcome.FREE
    return if (settle(across, down)) BlockOutcome.DONE else BlockOutcome.REFUSED
}

/** Solves with the numbers [across] and [down] at what those say, and tells whether they stayed there. */
private fun ConstraintModel.settle(across: Map<Int, Int>, down: Map<Int, Int>): Boolean {
    for ((number, x) in across) system[number] = numbers.x(x)
    for ((number, y) in down) system[number] = numbers.y(y)
    val told = across.keys + down.keys
    val isSolved = solve {
        told.forEach { wish(it) }
        for (body in bodies.values) if (!body.held.isLocked) wishUntoldToStay(body, told)
    }
    val isExact = across.all { (number, x) -> numbers.xAt(number) == x } && down.all { (number, y) -> numbers.yAt(number) == y }
    return isSolved && isExact
}

/** Brings [dragged] into all of [places] at once, as near to [from] as that lets it. */
internal fun ConstraintModel.snap(dragged: Constraint.Member, places: List<SnapPlace>, from: Point): Boolean {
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
internal fun ConstraintModel.snapWhole(ids: Set<Uuid>, grip: Point, places: List<SnapPlace>, from: Point): Point? {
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
private inline fun ConstraintModel.snap(at: PointAt, from: Point, addWishes: Wishes.() -> Unit): Boolean {
    val isDrawn = solve {
        addWishes()
        wish(at.x, numbers.x(from.x), SNAPPED_FROM)
        wish(at.y, numbers.y(from.y), SNAPPED_FROM)
    }
    return isDrawn && solve(addWishes)
}

/** Puts the ends of dimensions to what they are bound to, where nothing holds them elsewhere. */
internal fun ConstraintModel.bringDimensions() {
    fun isFreeDimension(member: Constraint.Member) = bodies.getValue(member.id).let { body ->
        body is DimensionBody && !body.held.isLocked && anchor(member)!!.x !in grounded
    }
    val open = boundEnds.toMutableList()
    val brought = HashSet<PointAt>()
    fun bring(from: Constraint.Member, to: Constraint.Member): Boolean {
        val (source, target) = anchor(from)!! to anchor(to)!!
        val isReady = !isFreeDimension(from) || source in brought
        if (!isReady || !isFreeDimension(to) || target in brought) return false
        system[target.x] = system[source.x]
        system[target.y] = system[source.y]
        return brought.add(target)
    }
    do {
        val done = open.filter { (a, b) -> bring(a, b) || bring(b, a) }
        open -= done.toSet()
    } while (done.isNotEmpty())
}

/** The weight of the wish to stay near the point that is snapped from. */
private const val SNAPPED_FROM = 1e-2
private const val NOTHING = 1e-9

/** Moves the items [ids] and the [places] by [way], or as near to there as the constraints let them, with the rest following. */
internal fun ConstraintModel.moveTowards(ids: Set<Uuid>, places: Set<Constraint.Member>, way: Point): Boolean {
    val points = (pointsOf(ids) + places.mapNotNull(::anchor)).distinct()
    val led = points.flatMap { listOf(it.x to numbers.length(way.x.toDouble()), it.y to numbers.length(way.y.toDouble())) }
        .filter { (number, _) -> number !in constants && number !in grounded }
    for ((number, by) in led) system[number] += by
    if (isFreeWith(ids)) return true
    val told = led.mapTo(HashSet()) { it.first }
    return solve {
        told.forEach { wish(it) }
        for (body in bodies.values) if (!body.held.isLocked) wishUntoldToStay(body, told)
    } && isMetWhenRounded()
}
