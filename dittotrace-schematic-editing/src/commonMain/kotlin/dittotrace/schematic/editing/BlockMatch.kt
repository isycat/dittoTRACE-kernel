package dittotrace.schematic.editing

import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.schematic.DrawingStyle
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Group
import dittotrace.schematic.Junction
import dittotrace.schematic.Label
import dittotrace.schematic.Line
import dittotrace.schematic.Note
import dittotrace.schematic.RuleArea
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetFile
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolOrientation
import dittotrace.schematic.moved
import dittotrace.schematic.renamed
import dittotrace.schematic.turned

/**
 * Finds which item of [block] each item in the group at [group] of [file] is. The block is taken where most of its items lie on those
 * of the group, so the group may have been moved and turned since it was placed.
 */
internal class BlockMatch(private val file: SheetFile, group: Int, private val block: Fragment, style: DrawingStyle) {
    /** The items of the block, where they are in the group, by the handles of those that stand for them. */
    val pairs = LinkedHashMap<Int, SchematicItem>()
    val gone: Set<Int>
    val new: List<SchematicItem>

    /** The groups in the group, and those in the block. */
    val oldGroups: List<Group>
    val newGroups: List<Group> = block.items.filterIsInstance<Group>()

    init {
        val handles = SheetDraft(file, Uuid.NIL).withMembers(setOf(group)) - group
        oldGroups = handles.map { file.items[it] }.filterIsInstance<Group>()
        val old = handles.filterTo(LinkedHashSet()) { file.items[it] !is Group }
        val items = block.items.filter { it !is Group }
        val left = placed(items, old.map { file.items[it] }, style).toMutableList()
        for (key in KEYS) pair(old, left, key)
        gone = old
        new = left
    }

    /** Pairs those of [old] with those of [left] that have the same [key], and takes them out of both. */
    private fun pair(old: MutableSet<Int>, left: MutableList<SchematicItem>, key: (SchematicItem) -> Any?) {
        val byKey = HashMap<Any, ArrayDeque<Int>>()
        for (handle in old) key(file.items[handle])?.let { byKey.getOrPut(it, ::ArrayDeque).addLast(handle) }
        left.removeAll { item ->
            val handle = key(item)?.let(byKey::get)?.removeFirstOrNull() ?: return@removeAll false
            pairs[handle] = item
            old.remove(handle)
        }
    }

    /** Whether the item at [handle] is other than [item] of the block that it stands for. */
    fun isChanged(handle: Int, item: SchematicItem): Boolean {
        val old = file.items[handle]
        return old !is Sheet && (old.plain() != item.plain() || (old is Symbol && item is Symbol && isDrawnAnew(old, item)))
    }

    /** Whether the block has another library symbol for [item] than the sheet has for [old]. */
    private fun isDrawnAnew(old: Symbol, item: Symbol): Boolean {
        val library = block.symbols[item.libraryName] ?: return false
        return file.librarySymbol(old)?.copy(id = library.id) != library
    }

    private companion object {
        /** What tells that two items are the same one, the surest first. */
        val KEYS: List<(SchematicItem) -> Any?> = listOf(
            { it.plain() },
            { item -> (item as? Symbol)?.let { listOf(it.source, it.unit, it.at) } },
            { item -> (item as? Symbol)?.let { listOf(it.source, it.unit, it.field(FieldKind.VALUE)?.text) } },
            { item -> (item as? Symbol)?.let { it.source to it.unit } },
            { item -> (item as? Symbol)?.let { it.at to it.unit } },
            { item -> (item as? Label)?.let { it.kind to it.at } },
            { item -> (item as? Label)?.let { it.kind to it.text } },
            { item -> (item as? Sheet)?.fileName?.substringAfterLast('/') },
        )

        /** [items] turned and moved to where most of them lie on [old]. */
        fun placed(items: List<SchematicItem>, old: List<SchematicItem>, style: DrawingStyle): List<SchematicItem> {
            val places = old.groupBy({ it.look() }, { it.anchor() })
            var best = items
            var most = 0
            for (turn in SymbolOrientation.entries) {
                val turned = if (turn == SymbolOrientation.TURN_0) items else items.map { it.turned(turn, Point.ZERO, style) }
                val votes = HashMap<Point, Int>()
                for (item in turned) {
                    val from = item.anchor() ?: continue
                    for (to in places[item.look()].orEmpty()) if (to != null) votes[to - from] = (votes[to - from] ?: 0) + 1
                }
                val (by, count) = votes.maxByOrNull { it.value } ?: continue
                if (count > most) {
                    most = count
                    best = turned.map { it.moved(by) }
                }
            }
            return best
        }

        /** What of an item is the same wherever it is. */
        fun SchematicItem.look(): Any? = when (this) {
            is Symbol -> listOf(source, unit, bodyStyle, orientation)
            is Label -> kind to text
            is Line -> ordered().let { it.kind to it.end - it.start }
            else -> this::class
        }

        fun SchematicItem.anchor(): Point? = when (this) {
            is Symbol -> at
            is Label -> at
            is Line -> ordered().start
            is Junction -> at
            is Note -> at
            else -> null
        }

        fun Line.ordered(): Line =
            if (kind == Line.Kind.NOTE || compareValuesBy(start, end, Point::x, Point::y) <= 0) this else copy(start = end, end = start)

        /** An item without what differs from one copy to the next. */
        fun SchematicItem.plain(): SchematicItem = when (val item = renamed(Uuid.NIL, isLocked = false)) {
            is Line -> item.ordered()
            is RuleArea -> item.copy(instances = emptyList())
            is Symbol -> item.copy(
                localName = null,
                pins = emptyList(),
                instances = emptyList(),
                fields = item.fields.map { if (it.kind == FieldKind.REFERENCE) it.withText("") else it },
            )
            else -> item
        }
    }
}
