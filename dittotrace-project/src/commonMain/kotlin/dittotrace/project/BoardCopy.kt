package dittotrace.project

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.ChangesWhatWasTaken
import dittotrace.board.Constraint
import dittotrace.board.Footprint
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.Taken
import dittotrace.board.editing.withoutUnusedNets
import dittotrace.board.members
import dittotrace.model.LayerSet

/** What of a board its copy starts with. */
data class BoardCopy(
    /** The parts where they are. */
    val parts: Boolean = true,

    /** Tracks, vias, zones and other copper. */
    val copper: Boolean = true,

    /** The outline, texts and other drawings. */
    val drawings: Boolean = true,

    /** The layers, what the board is made of, and its rules. */
    val rules: Boolean = true,
)

private fun BoardCopy.has(item: BoardItem) = when {
    item is Group || item is Constraint -> true
    item is Footprint -> parts
    item is Generator || item.layers.intersects(LayerSet.ALL_COPPER) -> copper
    else -> drawings
}

/** What of this board a [copy] starts with. */
@OptIn(ChangesWhatWasTaken::class)
internal fun Board.only(copy: BoardCopy): Board {
    val kept = HashMap<Int, BoardItem>()
    items.forEach { handle, item -> if (copy.has(item)) kept[handle] = item }
    dropEmpty(kept)
    val changed = edited {
        items.forEach { handle, item ->
            val new = kept[handle]
            if (new == null) {
                remove(handle)
            } else if (new !== item) {
                set(handle, new)
            }
        }
    }
    // What a copy starts without was not taken off it, and what it leaves out it never had.
    return if (copy.parts) changed.withoutUnusedNets() else changed.withoutUnusedNets().withTaken(Taken.AS_IT_IS)
}

/** Takes groups with nothing in them from [kept], and constraints that lack an item. A group can be all that another one has. */
private fun dropEmpty(kept: HashMap<Int, BoardItem>) {
    do {
        val ids = kept.values.flatMapTo(HashSet()) { item -> if (item is Footprint) item.ids() else listOf(item.id) }
        val gone = kept.filter { (_, item) ->
            when (item) {
                is Group -> item.members.none(ids::contains)
                is Constraint -> item.members.any { it.id != Constraint.ORIGIN && it.id !in ids }
                else -> false
            }
        }
        kept -= gone.keys
        for ((handle, item) in kept) if (item is Group) kept[handle] = item.copy(members = item.members.filter(ids::contains))
    } while (gone.isNotEmpty())
}

private fun Footprint.ids() = listOf(id) + fields.map { it.text.id } + pads.map { it.id } + drawings.map { it.id } + zones.map { it.id }
