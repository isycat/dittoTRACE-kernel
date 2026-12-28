package dittotrace.board.format

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Constraint
import dittotrace.board.Footprint
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.Zone
import dittotrace.model.Uuid
import dittotrace.yaml.ValueKind

/** The name of an item: its id, after that of the part it is in where it is in one. */
internal data class ItemName(val part: Uuid?, val id: Uuid) : Comparable<ItemName> {
    override fun compareTo(other: ItemName): Int = compareValuesBy(this, other, { it.part }, { it.id })

    override fun toString(): String = if (part == null) id.toString() else "$part/$id"

    companion object {
        fun parse(text: String): ItemName? {
            val (part, id) = text.split('/', limit = 2).let { if (it.size == 2) Uuid.parse(it[0]) to it[1] else null to it[0] }
            return Uuid.parse(id)?.takeIf { part != null || '/' !in text }?.let { ItemName(part, it) }
        }
    }
}

internal val ITEM_NAME: ValueKind<ItemName> =
    ValueKind("item", { word(it.toString()) }, { word().let { ItemName.parse(it) ?: fail("'$it' is no id of an item") } })

/** The ids of what something on the board names. */
private fun Board.references(): Set<Uuid> {
    val named = HashSet<Uuid>()
    items.forEach { _, item ->
        when (item) {
            is Group -> named += item.members
            is Generator -> named += item.members
            is Constraint -> item.members.mapTo(named) { it.id }
            is Zone -> item.rule?.repetition?.options?.anchor?.let { named += it }
            else -> {}
        }
    }
    nets.table.forEach { _, net ->
        net.firstEnd?.let { named += it }
        net.lastEnd?.let { named += it }
    }
    return named
}

/** Works out how a file calls the items that something names, among them those with the ids in [more]. */
internal class ItemNames(board: Board, shelf: FootprintShelf, boardName: String, more: Set<Uuid> = emptySet()) {
    private val inParts = HashMap<Uuid, ItemName>()

    /** The ids that have to be written with their items. */
    val named: Set<Uuid>

    init {
        val all = board.references() + more
        val left = all - board.handles.keys
        if (left.isNotEmpty()) {
            for (part in board.all<Footprint>()) {
                if (part.items.any { it.id in left }) addItems(part, shelf, boardName, board.layers.copperCount)
            }
        }
        named = all + inParts.filterKeys { it in left }.values.mapNotNull { it.part }
    }

    /** Pairs what is in [part] with what is in its file, where ids follow from what the items are. */
    private fun addItems(part: Footprint, shelf: FootprintShelf, boardName: String, copperLayers: Int) {
        val seen = part.fromFront(copperLayers)
        val file = checkNotNull(shelf.find(shelf.nameOf(boardName, part))).contents
        fun add(items: List<BoardItem>, order: List<Int>, inFile: List<BoardItem>) =
            order.forEachIndexed { i, at -> inParts[items[at].id] = ItemName(part.id, inFile[i].id) }
        add(seen.pads, FileOrder.pads.indices(seen.pads.map { it.contents() }), file.pads)
        add(seen.drawings, FileOrder.drawings.indices(seen.drawings.map { it.contents() }), file.drawings)
        add(seen.points, FileOrder.points.indices(seen.points), file.points)
        add(seen.zones, FileOrder.zones.indices(seen.zones.map { it.contents() }), file.zones)
        add(seen.groups, seen.groups.indices.toList(), file.groups)
        for (field in seen.fields) inParts[field.text.id] = ItemName(part.id, field.text.id)
    }

    fun nameOf(id: Uuid): ItemName = inParts[id] ?: ItemName(null, id)
}

/** Finds the items that a file calls by name. */
internal class NamedItems(parts: List<Footprint>) {
    private val parts = parts.associateBy { it.id }
    private val ids = HashMap<Uuid, Set<Uuid>>()

    fun idOf(name: ItemName): Uuid {
        val part = parts[name.part ?: return name.id] ?: return name.id
        val inPart = ids.getOrPut(part.id) { part.items.mapTo(HashSet()) { it.id } }
        val id = IdMixer(IdMixer.Kind.PART_ITEM).add(part.id).add(name.id).id()
        return if (id in inPart) id else name.id
    }
}
