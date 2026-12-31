package dittotrace.board.handles

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.board.Dimension
import dittotrace.board.Footprint
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.ItemKey
import dittotrace.board.Pad
import dittotrace.board.Track
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.drawing.Figure
import dittotrace.model.Uuid

/** What an item does in a block that is dragged. */
enum class DragKind {
    /** The router moves it, and the tracks that end on it follow. */
    ROUTED,

    /** It changes its form where some of its handles are chosen, and moves whole where none is. */
    RESHAPED,

    /** It moves whole. */
    RIGID,

    /** It can not be dragged in a block. */
    FIXED,
}

/** What this item does in a block. [isPart]: it is in a footprint. [isInEditor]: the board is a footprint that is edited. */
fun BoardItem.dragKind(isPart: Boolean = false, isInEditor: Boolean = false): DragKind = when (this) {
    is Track, is Via, is Footprint -> if (isInEditor) DragKind.FIXED else DragKind.ROUTED
    is Pad -> if (isInEditor) DragKind.RIGID else DragKind.ROUTED
    is Zone, is Dimension -> if (isPart) DragKind.RIGID else DragKind.RESHAPED
    is BoardShape -> when (figure) {
        is Figure.Arc, is Figure.Circle, is Figure.Bezier -> DragKind.RIGID
        else -> if (isPart) DragKind.RIGID else DragKind.RESHAPED
    }
    is Generator -> when (type) {
        Generator.VIA_STITCH -> DragKind.RESHAPED
        Generator.TUNING_PATTERN, Generator.VIA_STACK -> DragKind.RIGID
        else -> DragKind.FIXED
    }
    is Group, is Constraint -> DragKind.FIXED
    else -> DragKind.RIGID
}

/**
 * The items of a selection that are dragged: the members of groups in the place of these, each item once and in order. Parts of a
 * footprint that is dragged too are left out.
 */
fun Board.dragged(selection: List<ItemKey>): List<ItemKey> {
    val found = LinkedHashSet<ItemKey>()
    val groups = HashSet<Int>()
    fun add(key: ItemKey) {
        val group = items.find(key.handle) as? Group
        if (group ==
            null
        ) {
            found += key
        } else if (groups.add(key.handle)) {
            group.members.forEach { id -> handles[id]?.let { add(ItemKey(it)) } }
        }
    }
    selection.forEach(::add)
    return found.filter { it.part == ItemKey.Part.WHOLE || ItemKey(it.handle) !in found }
}

/** Whether any constraint is about the item [id], be it one that only measures or that lacks another item. */
fun Board.isConstrained(id: Uuid): Boolean =
    all<Constraint>().any { it.isAbout(id) } || all<Footprint>().any { footprint -> footprint.constraints.any { it.isAbout(id) } }

private fun Constraint.isAbout(id: Uuid) = members.any { it.id == id }
