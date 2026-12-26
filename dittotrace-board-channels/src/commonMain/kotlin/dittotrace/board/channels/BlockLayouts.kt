package dittotrace.board.channels

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.renewed
import dittotrace.model.Uuid

/** Whether the group is laid out as the block that this comes from says already, so that nothing on [board] changes with it. */
fun BlockLayout.Done.isLike(board: Board): Boolean = board.lookOfItems() == this.board.lookOfItems()

/** How often each item is there, whatever its ids are. */
private fun Board.lookOfItems(): Map<BoardItem, Int> {
    val counts = HashMap<BoardItem, Int>()
    items.forEach { _, item ->
        val plain = item.renewed { Uuid.NIL }
        counts[plain] = (counts[plain] ?: 0) + 1
    }
    return counts
}
