package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardDrawing
import dittotrace.board.BoardItem
import dittotrace.board.BoardTable
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.ItemKey
import dittotrace.model.Command
import dittotrace.model.Outcome
import dittotrace.model.TextQuery

/** A text in which something was found, at [ranges] of it: that of the item [key], or of a [cell] of a table. */
data class FoundText(val key: ItemKey, val cell: Int?, val text: String, val ranges: List<IntRange>)

/** Where to look for a text on a board. */
data class SearchScope(
    /** Only in these items. */
    val items: Set<Int>? = null,
    /** Only in fields of footprints of these names; null for all texts. */
    val fields: Set<String>? = null,
    val findsHiddenFields: Boolean = true,
)

private class BoardWords(val key: ItemKey, val cell: Int?, val text: String)

/** All texts that [query] finds something in, those of footprints too. */
fun Board.find(query: TextQuery, scope: SearchScope = SearchScope()): List<FoundText> {
    val found = ArrayList<FoundText>()
    items.forEach { handle, item ->
        if (scope.items != null && handle !in scope.items) return@forEach
        for (words in wordsOf(handle, item, scope)) {
            val ranges = query.find(words.text)
            if (ranges.isNotEmpty()) found += FoundText(words.key, words.cell, words.text, ranges)
        }
    }
    return found
}

/** The nets that [query] finds by their names, by their handles. */
fun Board.findNets(query: TextQuery): List<Int> = buildList {
    nets.table.forEach { handle, net -> if (query.isIn(net.name)) add(handle) }
}

private fun wordsOf(handle: Int, item: BoardItem, scope: SearchScope): List<BoardWords> {
    if (item !is Footprint) return if (scope.fields == null) wordsOf(ItemKey(handle), item) else emptyList()
    val fields = item.fields.withIndex()
        .filter { (_, field) -> (scope.fields == null || field.name in scope.fields) && (scope.findsHiddenFields || field.isVisible) }
        .map { (i, field) -> BoardWords(ItemKey(handle, ItemKey.Part.FIELD, i), null, field.value) }
    if (scope.fields != null) return fields
    return fields + item.drawings.flatMapIndexed { i, drawing -> wordsOf(ItemKey(handle, ItemKey.Part.DRAWING, i), drawing) }
}

private fun wordsOf(key: ItemKey, item: BoardItem): List<BoardWords> = when (item) {
    is BoardText -> listOf(BoardWords(key, null, item.content.text))
    is BoardTextBox -> listOf(BoardWords(key, null, item.content.text))
    is BoardTable -> item.body.cells.mapIndexed { i, cell -> BoardWords(key, i, cell.box.content.text) }
    else -> emptyList()
}

/**
 * Puts [new] in the place of what [query] finds in the texts [found]. The references of footprints are left alone unless
 * [replacesReferences], as they tie them to the schematic.
 */
data class ReplaceTexts(val query: TextQuery, val new: String, val found: List<FoundText>, val replacesReferences: Boolean = false) :
    Command<Board> {
    override val name get() = "Replace"

    override fun applyTo(design: Board): Outcome<Board> {
        val byItem = found.groupBy { it.key.handle }
        design.refusal(byItem.keys)?.let { return it }
        return design.orSame(
            design.edited {
                for ((handle, spots) in byItem) set(handle, spots.fold(get(handle)) { item, spot -> replaced(item, spot) })
            },
        )
    }

    private fun replaced(item: BoardItem, spot: FoundText): BoardItem {
        if (item !is Footprint) return worded(item, spot.cell)
        return when (spot.key.part) {
            ItemKey.Part.FIELD -> item.copy(
                fields = item.fields.mapIndexed { i, field ->
                    val isKept = i != spot.key.index || (field.name == FootprintField.REFERENCE && !replacesReferences)
                    if (isKept) field else field.copy(text = worded(field.text, null) as BoardText)
                },
            )
            ItemKey.Part.DRAWING -> item.copy(
                drawings = item.drawings.mapIndexed { i, old -> if (i == spot.key.index) worded(old, spot.cell) as BoardDrawing else old },
            )
            else -> item
        }
    }

    private fun worded(item: BoardItem, cell: Int?): BoardItem = when (item) {
        is BoardText -> worded(item.content.text)?.let { item.copy(content = item.content.copy(text = it), drawn = null) }
        is BoardTextBox -> worded(item)
        is BoardTable -> item.copy(
            body = item.body.copy(
                cells = item.body.cells.mapIndexed { i, old -> if (i == cell) old.copy(box = worded(old.box) ?: old.box) else old },
            ),
        )
        else -> null
    } ?: item

    private fun worded(box: BoardTextBox): BoardTextBox? =
        worded(box.content.text)?.let { box.copy(content = box.content.copy(text = it), drawn = null) }

    /** The new text, or null where it stays the same. */
    private fun worded(text: String): String? = query.replace(text, new).takeIf { it != text }
}
