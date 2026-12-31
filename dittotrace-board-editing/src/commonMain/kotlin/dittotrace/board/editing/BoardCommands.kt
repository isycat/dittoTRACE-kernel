package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.ItemKey
import dittotrace.board.TurnOver
import dittotrace.board.changeTo
import dittotrace.board.find
import dittotrace.board.flipped
import dittotrace.board.members
import dittotrace.board.moved
import dittotrace.board.replace
import dittotrace.board.rotated
import dittotrace.board.withMembers
import dittotrace.geometry.Angle
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.model.Command
import dittotrace.model.Layer
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import kotlin.random.Random

/** Where the ids of new items come from, so that a command makes the same ones each time it is applied. */
internal fun Uuid.toRandom(): Random = Random(high xor low)

/** [after], or this board itself where that says the same, so that there is nothing to undo then. */
internal fun Board.orSame(after: Board): Outcome.Done<Board> {
    val change = changeTo(after, "")
    return Outcome.Done(if (change.items.isEmpty() && change.frame == null) this else after)
}

/** Says which of [handles] are not on the board, or null where all are. */
internal fun Board.missing(handles: Collection<Int>): Outcome.Refused? =
    handles.filter { it !in items }.ifEmpty { null }?.let { Outcome.Refused("Some items are not on the board", it) }

/** Says which of [handles] are not on the board or, they or what is in them, locked. Null where all can be changed. */
internal fun Board.refusal(handles: Collection<Int>): Outcome.Refused? {
    missing(handles)?.let { return it }
    val locked = withMembersOf(handles).filter { items[it].isLocked }
    return if (locked.isEmpty()) null else Outcome.Refused("Some items are locked", locked)
}

internal fun Board.withMembersOf(handles: Collection<Int>): Set<Int> = withMembers(handles.map { items[it].id })

private fun Board.changed(handles: Collection<Int>, change: (BoardItem) -> BoardItem): Outcome<Board> =
    refusal(handles) ?: orSame(edited { for (handle in withMembersOf(handles)) set(handle, change(get(handle))) })

/** Puts new items on a board. */
data class AddItems(val items: List<BoardItem>) : Command<Board> {
    override val name get() = "Add"

    override fun applyTo(design: Board): Outcome<Board> {
        val known = items.mapNotNull { design.handles[it.id] }
        if (known.isNotEmpty()) return Outcome.Refused("Some items are on the board already", known)
        return Outcome.Done(if (items.isEmpty()) design else design.edited { items.forEach(::add) })
    }
}

/**
 * Puts other items in the place of those that the keys name, as a change of their properties does, their locks among them. What is
 * in a footprint is in the frame of that, and stays of its kind.
 */
data class ChangeItems(val items: Map<ItemKey, BoardItem>, override val name: String = "Change") : Command<Board> {
    override fun applyTo(design: Board): Outcome<Board> {
        val wrong = items.filter { (key, item) ->
            val before = design.items.find(key)
            before == null || (key.part != ItemKey.Part.WHOLE && before::class != item::class)
        }
        if (wrong.isNotEmpty()) return Outcome.Refused("Some items are not on the board", wrong.keys.map { it.handle }.distinct())
        return design.orSame(design.edited { for ((key, item) in items) replace(key, item) })
    }
}

/** Takes items off a board, with all that is in the groups among them. A group that has nothing in it then goes too. */
data class DeleteItems(val items: Set<Int>) : Command<Board> {
    override val name get() = "Delete"

    override fun applyTo(design: Board): Outcome<Board> {
        design.refusal(items)?.let { return it }
        return Outcome.Done(design.withoutAll(design.withMembersOf(items)))
    }
}

/** This board without the items [handles], and without the groups that had nothing else in them. */
internal fun Board.withoutAll(handles: Set<Int>): Board {
    if (handles.isEmpty()) return this
    val gone = handles.toMutableSet()
    val holders = ArrayList<Pair<Int, BoardItem>>()
    items.forEach { handle, item -> if (item.members.isNotEmpty() && handle !in gone) holders += handle to item }
    val ids = addEmpty(holders, gone, gone.mapTo(HashSet()) { items[it].id })
    return edited {
        gone.forEach(::remove)
        for ((handle, item) in holders) if (handle !in gone && item.members.any(ids::contains)) set(handle, item.without(ids))
    }
}

/** Adds to [gone] those of [holders] that have nothing without the items [ids], and gives the ids with theirs. */
private fun addEmpty(holders: List<Pair<Int, BoardItem>>, gone: MutableSet<Int>, ids: Set<Uuid>): Set<Uuid> {
    val empty = holders.filter { (handle, item) -> handle !in gone && item is Group && ids.containsAll(item.members) }
    empty.mapTo(gone) { it.first }
    // A group can be all that another has.
    return if (empty.isEmpty()) ids else addEmpty(holders, gone, ids + empty.map { it.second.id })
}

private fun BoardItem.without(ids: Set<Uuid>): BoardItem = when (this) {
    is Group -> copy(members = members - ids)
    is Generator -> copy(members = members - ids)
    else -> this
}

/** Moves each item by what is given for it, and all that is in the groups among them. What is in a footprint can move in it. */
data class MoveItems(val moves: Map<ItemKey, Point>) : Command<Board> {
    constructor(items: Set<Int>, by: Point) : this(items.associate { ItemKey(it) to by })

    override val name get() = "Move"

    override fun applyTo(design: Board): Outcome<Board> {
        val (whole, parts) = moves.keys.partition { it.part == ItemKey.Part.WHOLE }
        design.refusal(whole.map { it.handle })?.let { return it }
        val lost = parts.filter { design.items.find(it) == null }
        if (lost.isNotEmpty()) return Outcome.Refused("Some footprints do not have those parts", lost.map { it.handle }.distinct())
        val ways = LinkedHashMap<Int, Point>()
        for (key in whole) for (handle in design.withMembersOf(listOf(key.handle))) ways.getOrPut(handle) { moves.getValue(key) }
        val moved = design.edited { for ((handle, way) in ways) if (way != Point.ZERO) set(handle, get(handle).moved(way)) }
        // A part goes along with its footprint where that moves too.
        val own = parts.filter { it.handle !in ways }
        return design.orSame(own.fold(moved) { board, key -> board.withMoved(key, moves.getValue(key)) })
    }
}

/** Turns items about [center], with all that is in the groups among them. */
data class TurnItems(val items: Set<Int>, val center: Point, val by: Angle) : Command<Board> {
    override val name get() = "Rotate"

    override fun applyTo(design: Board): Outcome<Board> = design.changed(items) { it.rotated(center, by) }
}

/** Turns items over to the other side of the board about [center], with all that is in the groups among them. */
data class FlipItems(val items: Set<Int>, val center: Point, val way: Flip = Flip.TOP_BOTTOM) : Command<Board> {
    override val name get() = "Change Side"

    override fun applyTo(design: Board): Outcome<Board> {
        val turn = TurnOver(way, design.layers.copperCount)
        return design.changed(items) { it.flipped(center, turn) }
    }
}

/** Mirrors items in the line of [axis] on the side where they are. It is refused where one has no mirror image, as footprints. */
data class MirrorItems(val items: Set<Int>, val axis: Segment) : Command<Board> {
    override val name get() = "Mirror"

    override fun applyTo(design: Board): Outcome<Board> {
        design.refusal(items)?.let { return it }
        val mirrored = design.withMirrored(items.map { design.items[it].id }, axis)
        if (mirrored.left.isEmpty()) return design.orSame(mirrored.board)
        return Outcome.Refused("Some items have no mirror image", mirrored.left.map(design.handles::getValue))
    }
}

/** Lets each item have the place of the next, and the last that of the first; pads by the middles of their copper on [layer]. */
data class SwapItems(val items: List<ItemKey>, val layer: Layer = Layer.FRONT_COPPER) : Command<Board> {
    override val name get() = "Swap"

    override fun applyTo(design: Board): Outcome<Board> =
        design.refusal(items.map { it.handle }) ?: design.orSame(design.withSwapped(items, layer))
}

/** Makes a group of items. Those that are in another group leave that. */
data class GroupItems(val items: Set<Int>, val id: Uuid, val called: String = "") : Command<Board> {
    override val name get() = "Group"

    override fun applyTo(design: Board): Outcome<Board> {
        if (items.isEmpty()) return Outcome.Refused("There is nothing to group")
        design.missing(items)?.let { return it }
        if (id in design.handles) return Outcome.Refused("Some items are on the board already", listOf(design.handles.getValue(id)))
        val members = items.map { design.items[it].id }
        val others = ArrayList<Pair<Int, Group>>()
        design.items.forEach { handle, item -> if (item is Group && item.members.any(members::contains)) others += handle to item }
        return Outcome.Done(
            design.edited {
                for ((handle, group) in others) {
                    val left = group.members - members.toSet()
                    if (left.isEmpty() && handle !in items) remove(handle) else set(handle, group.copy(members = left))
                }
                add(Group(id, called, members))
            },
        )
    }
}

/** Takes groups apart. What was in them stays, in the group that they were in. */
data class UngroupItems(val groups: Set<Int>) : Command<Board> {
    override val name get() = "Ungroup"

    override fun applyTo(design: Board): Outcome<Board> {
        design.missing(groups)?.let { return it }
        val others = groups.filter { design.items[it] !is Group }
        if (others.isNotEmpty()) return Outcome.Refused("Only groups can be taken apart", others)
        val members = groups.associate { handle -> (design.items[handle] as Group).let { it.id to it.members } }
        fun parts(id: Uuid): List<Uuid> = members[id]?.flatMap(::parts) ?: listOf(id)
        val outer = ArrayList<Pair<Int, Group>>()
        design.items.forEach { handle, item ->
            if (item is Group && handle !in groups && item.members.any(members::containsKey)) outer += handle to item
        }
        return design.orSame(
            design.edited {
                groups.forEach(::remove)
                for ((handle, group) in outer) set(handle, group.copy(members = group.members.flatMap(::parts)))
            },
        )
    }
}
