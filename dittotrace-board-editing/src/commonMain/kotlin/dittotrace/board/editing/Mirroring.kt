package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.mirrored
import dittotrace.drawing.Figure
import dittotrace.geometry.Segment
import dittotrace.model.Uuid

/** A [board] with items mirrored, and the items that were [left] as they were because they have no mirror image. */
class Mirrored(val board: Board, val left: Set<Uuid>)

/**
 * This board with the items [ids] mirrored in the line of [axis], each on the side of the board where it is. A group or generator
 * goes with all its members, or stays whole where one of them can not be mirrored. Constraints follow the ends of arcs.
 */
fun Board.withMirrored(ids: Collection<Uuid>, axis: Segment): Mirrored {
    val left = LinkedHashSet<Uuid>()
    val changed = LinkedHashMap<Int, BoardItem>()
    for (id in ids) {
        val images = withMembers(listOf(id)).associateWith { items[it].mirrored(axis) }
        val whole = images.entries.mapNotNull { (handle, image) -> image?.let { handle to it } }
        if (images.isNotEmpty() && whole.size == images.size) changed += whole else left += id
    }
    val turnedArcs = changed.values.filter { it is BoardShape && it.isArc }.mapTo(HashSet()) { it.id }
    val board = edited { for ((handle, item) in changed) set(handle, item) }
    return Mirrored(if (turnedArcs.isEmpty()) board else board.withArcEndsSwapped(turnedArcs), left)
}

private val BoardShape.isArc: Boolean get() = figure.let { it is Figure.Arc || (it is Figure.Ellipse && it.isArc) }

/** This board with the constraints of the arcs [ids] following their ends, which have changed places as a mirror does it. */
fun Board.withArcEndsSwapped(ids: Set<Uuid>): Board {
    val other = mapOf(Constraint.Anchor.START to Constraint.Anchor.END, Constraint.Anchor.END to Constraint.Anchor.START)
    val constraints = ArrayList<Pair<Int, Constraint>>()
    items.forEach { handle, item ->
        if (item is Constraint && item.members.any { it.id in ids && it.anchor in other }) constraints += handle to item
    }
    if (constraints.isEmpty()) return this
    return edited {
        for ((handle, constraint) in constraints) {
            val members = constraint.members.map { if (it.id in ids) it.copy(anchor = other[it.anchor] ?: it.anchor) else it }
            set(handle, constraint.copy(members = members))
        }
    }
}

/** The handles of the items [ids] and of all that is in the groups and generators among them, each once. */
internal fun Board.withMembers(ids: Collection<Uuid>): Set<Int> {
    val found = LinkedHashSet<Int>()
    val left = ArrayDeque(ids)
    while (left.isNotEmpty()) {
        val handle = handles[left.removeFirst()] ?: continue
        if (found.add(handle)) left += items[handle].members
    }
    return found
}

internal val BoardItem.members: List<Uuid> get() = when (this) {
    is Group -> members
    is Generator -> members
    else -> emptyList()
}
