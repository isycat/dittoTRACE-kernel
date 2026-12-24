package dittotrace.board.constraints

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.board.Footprint
import dittotrace.geometry.Point
import dittotrace.model.Uuid

/**
 * A [board] whose constraints were met again. Where that could not be done it is as before and [isSolved] is false. [state] is what is
 * known of the constraints then, null where there are none or they were not solved, and [changed] has the ids of the items that moved.
 */
class Solution(val board: Board, val isSolved: Boolean = false, val state: ConstraintState? = null, val changed: Set<Uuid> = emptySet()) {
    val isFullyConstrained: Boolean get() = isSolved && state?.freedom == 0
    val isOverConstrained: Boolean get() = state?.conflicting.orEmpty().isNotEmpty()
}

/** This board with the items of [model] as it has them, and the values of the constraints that measure them. */
internal fun Board.with(model: ConstraintModel, changed: MutableCollection<Uuid>? = null): Board {
    val board = model.appliedTo(this, changed)
    val measured = model.measured()
    if (measured.isEmpty()) return board
    val handles = handles
    return board.edited { for (constraint in measured) set(handles.getValue(constraint.id), constraint) }
}

/** How [dragged] is brought to a point: see [Board.dragged]. */
class DragOptions(
    /** Whether lines and arcs that turn keep their size. */
    val isSteady: Boolean = false,
    /** Items that were changed and need not stay as they are. */
    val edited: Set<Uuid> = emptySet(),
    /** Another place that is brought to a point of its own at the same time. */
    val together: Pair<Constraint.Member, Point>? = null,
    /** Items that must not change. */
    val fixed: Set<Uuid> = emptySet(),
    /** Whether the dragged item only moves and keeps its shape. */
    val keepsShape: Boolean = false,
)

/** This board with the place [dragged] on an item brought to [to], or as near to it as the constraints let it. */
fun Board.dragged(dragged: Constraint.Member, to: Point, options: DragOptions = DragOptions()): Solution =
    ConstraintGraph(this).dragged(dragged, to, options)

private fun ConstraintGraph.dragged(dragged: Constraint.Member, to: Point, options: DragOptions): Solution {
    val cluster = cluster(dragged.id)
    if (cluster.items.isEmpty() || cluster.constraints.isEmpty()) return Solution(board)
    val model = ConstraintModel(cluster, options.fixed)
    if (!options.run { model.drag(dragged, to, isSteady, edited, together, keepsShape) }) return Solution(board)
    val changed = LinkedHashSet<Uuid>()
    val solved = board.with(model, changed)
    return Solution(solved, true, model.state(), changed)
}

/** The place on this item that is held while its constraints are met, the first it has. */
private fun BoardItem.firstAnchor(): Pair<Constraint.Member, Point>? = anchorPoints().firstOrNull()?.let { it.of(this) to it.at }

/** The item with [id] on this board or in one of its footprints, where it is on the board, if constraints can be about it. */
fun Board.constrainable(id: Uuid): HeldItem? {
    handles[id]?.let { handle -> return items[handle].takeIf { it.isConstrainable }?.let { HeldItem(it, handle) } }
    var found: HeldItem? = null
    items.forEach { handle, item ->
        if (found == null && item is Footprint) {
            val pad = item.pads.indexOfFirst { it.id == id }
            val drawing = item.drawings.indexOfFirst { it.id == id && it.isConstrainable }
            if (pad >= 0) found = HeldItem(item.pads[pad].copy(at = item.placed.pads[pad].at), handle, item)
            if (drawing >= 0) found = HeldItem(item.placed.drawings[drawing], handle, item)
        }
    }
    return found
}

/** Where on this board [member] is, null where it has no such place. */
fun Board.positionOf(member: Constraint.Member): Point? =
    constrainable(member.id)?.item?.anchorPoints()?.find { it.anchor == member.anchor && it.index == member.index }?.at

/** This board, which has [constraint] already, with its items changed to meet it. Those in [fixed] stay as they are. */
fun Board.withMet(constraint: Constraint, fixed: Set<Uuid> = emptySet()): Solution {
    val first = constraint.members.firstOrNull() ?: return Solution(this)
    val (member, at) = if (first.anchor == Constraint.Anchor.WHOLE) {
        (constrainable(first.id)?.item as? BoardShape)?.firstAnchor()
    } else {
        positionOf(first)?.let { first to it }
    } ?: return Solution(this)
    return dragged(member, at, DragOptions(isSteady = true, fixed = fixed, keepsShape = fixed.isNotEmpty()))
}

/**
 * The items that stay as they are when [constraint] is new: the line or curve that a point is put on, unless the point can not move.
 */
fun Board.referencesOf(constraint: Constraint): Set<Uuid> {
    if (constraint.kind != Constraint.Kind.POINT_ON_LINE && constraint.kind != Constraint.Kind.MIDPOINT) return emptySet()
    if (constraint.members.size != 2) return emptySet()
    val (point, on) = constraint.members
    if (point.id == on.id || on.anchor != Constraint.Anchor.WHOLE || constrainable(on.id)?.item !is BoardShape) return emptySet()
    val isHeld = constrainable(point.id)?.isLocked == true ||
        all<Constraint>().any { it.kind == Constraint.Kind.FIXED_POSITION && it.members.firstOrNull() == point }
    return if (isHeld) emptySet() else setOf(on.id)
}

/** This board with the constraints met again after the shapes [ids] were changed. */
fun Board.withShapesMet(ids: Collection<Uuid>): Solution {
    val visited = HashSet<Uuid>()
    val changed = LinkedHashSet<Uuid>()
    val graph = ConstraintGraph(this)
    var board = this
    for (id in ids) {
        if (id !in graph || id in visited) continue
        val (member, at) = graph.item(id)?.item?.firstAnchor() ?: continue
        val cluster = graph.cluster(id, visited)
        val edited = cluster.items.map { it.id }.filterTo(HashSet()) { it in ids }
        val model = ConstraintModel(cluster)
        if (model.drag(member, at, edited = edited)) board = board.with(model, changed)
    }
    return Solution(board, isSolved = true, changed = changed)
}

/**
 * This board with everything else following the items [ids], which were changed and stay as they are. Null where the constraints do not
 * let it. If the items were only moved, by [areMoved], what they take along whole needs nothing.
 */
fun Board.withOthersFollowing(ids: Set<Uuid>, areMoved: Boolean = false): Solution? {
    val models = ConstraintGraph(this).clusters(ids).filter { it.items.isNotEmpty() }.map { ConstraintModel(it, ids) }
        .filter { !it.isEmpty && !(areMoved && it.isFreeWith(ids)) }
    if (models.any { !it.settle(isSteady = true) || !it.isMet() }) return null
    val changed = LinkedHashSet<Uuid>()
    return Solution(models.fold(this) { board, model -> board.with(model, changed) }, isSolved = true, changed = changed)
}

/** This board with everything else following the circle, arc or ellipse [id], which was given another radius. */
fun Board.withRadiusFollowed(id: Uuid): Solution {
    val graph = ConstraintGraph(this)
    if (id !in graph) return Solution(this)
    val model = ConstraintModel(graph.cluster(id))
    if (model.isEmpty || !model.followRadius(id)) return Solution(this)
    val changed = LinkedHashSet<Uuid>()
    return Solution(with(model, changed), isSolved = true, changed = changed)
}

/** This board with the constraints of the arcs [ids] following their ends, which have changed places as a mirror does it. */
fun Board.withArcEndsSwapped(ids: Set<Uuid>): Board {
    val other = mapOf(Constraint.Anchor.START to Constraint.Anchor.END, Constraint.Anchor.END to Constraint.Anchor.START)
    return edited {
        this@withArcEndsSwapped.items.forEach { handle, item ->
            if (item is Constraint && item.members.any { it.id in ids && it.anchor in other }) {
                val members = item.members.map { if (it.id in ids) it.copy(anchor = other[it.anchor] ?: it.anchor) else it }
                set(handle, item.copy(members = members))
            }
        }
    }
}

/** The places of the items [ids] that constraints fix. */
fun Board.fixedPositions(ids: Set<Uuid>): List<Point> = all<Constraint>().filter { it.kind == Constraint.Kind.FIXED_POSITION }
    .flatMap { it.members }.filter { it.id in ids }.mapNotNull(::positionOf).distinct()
