package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.find
import dittotrace.board.isHeld
import dittotrace.board.moved
import dittotrace.board.view.BoardView
import dittotrace.board.view.FootprintItem
import dittotrace.board.withMembers
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.movesForEqualGaps
import dittotrace.geometry.movesForEqualSteps

/** What of items is brought in line. */
enum class Edge(internal val isAcross: Boolean) {
    LEFT(true),
    CENTER(true),
    RIGHT(true),
    TOP(false),
    MIDDLE(false),
    BOTTOM(false),
    ;

    internal fun of(box: Box): Int = when (this) {
        LEFT -> box.left
        CENTER -> box.center.x
        RIGHT -> box.right
        TOP -> box.top
        MIDDLE -> box.center.y
        BOTTOM -> box.bottom
    }

    internal fun way(by: Int): Point = if (isAcross) Point(by, 0) else Point(0, by)
}

/** How items are spread between the first and the last of them: with equal gaps, or with their middles equally far apart. */
enum class Spread { GAPS, CENTERS }

/** Something that moves as one, and the box that is brought in line. */
private class Block(val key: ItemKey, val box: Box, val isLocked: Boolean)

/**
 * The board with [items] in line with one of them: the one at [at], or else the one that is farthest to the side they go to. Those
 * that are locked stay, and the others go to them. A pad of a footprint takes that along.
 */
fun BoardView.withAligned(items: List<ItemKey>, edge: Edge, at: Point? = null): Board {
    val farthestFirst = compareBy<Block> { edge.of(it.box) }.let { if (edge == Edge.RIGHT || edge == Edge.BOTTOM) it.reversed() else it }
    val blocks = blocksOf(items).sortedWith(farthestFirst)
    val (locked, loose) = blocks.partition { it.isLocked }
    val targets = locked.ifEmpty { loose }
    val target = targets.find { at != null && at in it.box } ?: targets.firstOrNull() ?: return board
    val goal = edge.of(target.box)
    return loose.fold(board) { board, block -> board.withMoved(block.key, edge.way(goal - edge.of(block.box))) }
}

/** The board with [items] spread between the outer two of them, side by side where [isAcross] and else one below the other. */
fun BoardView.withSpread(items: List<ItemKey>, isAcross: Boolean, spread: Spread): Board {
    val (start, middle, end) = if (isAcross) listOf(Edge.LEFT, Edge.CENTER, Edge.RIGHT) else listOf(Edge.TOP, Edge.MIDDLE, Edge.BOTTOM)
    val order = if (spread == Spread.GAPS) start else middle
    val blocks = blocksOf(items).filterNot { it.isLocked }.sortedBy { order.of(it.box) }

    fun all(edge: Edge) = IntArray(blocks.size) { edge.of(blocks[it].box) }
    val moves = if (spread == Spread.GAPS) movesForEqualGaps(all(start), all(end)) else movesForEqualSteps(all(middle))
    return blocks.withIndex().fold(board) { board, (i, block) -> board.withMoved(block.key, start.way(moves[i])) }
}

private fun BoardView.blocksOf(items: List<ItemKey>): List<Block> {
    val whole = items.filter { it.part == ItemKey.Part.WHOLE }
    val inGroups = whole.flatMapTo(HashSet()) { board.withMembers(listOf(board.items[it.handle].id)) - it.handle }
    return items.filterNot { it.handle in inGroups }.mapNotNull { key ->
        val item = board.items.find(key.handle) ?: return@mapNotNull null
        val moving = if (key.part == ItemKey.Part.PAD) ItemKey(key.handle) else key
        val isInPlace = moving == key && key.part != ItemKey.Part.WHOLE && item is Footprint
        Block(moving, boxOf(key), if (isInPlace) checkNotNull(get(key)).item.isLocked else board.isHeld(key.handle))
    }.filterNot { it.box.isEmpty }.distinctBy { it.key }
}

private fun BoardView.boxOf(key: ItemKey): Box {
    if (key.part != ItemKey.Part.WHOLE) return get(key)?.box ?: Box.EMPTY
    return board.withMembers(listOf(board.items[key.handle].id)).fold(Box.EMPTY) { box, handle ->
        when (val item = get(ItemKey(handle))) {
            null -> box
            is FootprintItem -> box.merged(item.form.boxWithoutTexts)
            else -> box.merged(item.box)
        }
    }
}
