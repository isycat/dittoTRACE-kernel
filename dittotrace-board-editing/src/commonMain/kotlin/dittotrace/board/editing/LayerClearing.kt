package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.Track
import dittotrace.board.Via
import dittotrace.board.relayered
import dittotrace.model.Layer

/**
 * The board without what is on [layer] only. What is on others too stays on those: tracks and shapes lose their openings in a solder
 * mask, and vias stay unless they end on the layer. Footprints keep all they have.
 */
fun Board.withoutItemsOn(layer: Layer): Board = edited {
    items.forEach { handle, item ->
        val left = item.without(layer)
        if (left == null) {
            remove(handle)
        } else if (left !== item) {
            set(handle, left)
        }
    }
}

/** This item where nothing is on [layer] any more, or null where nothing is left of it. */
internal fun BoardItem.without(layer: Layer): BoardItem? = when {
    this is Footprint || (this is Via && kind == Via.Kind.THROUGH) || layer !in layers -> this
    this is Track && this.layer != layer -> withMask(false, maskMargin)
    this is BoardShape && this.layer != layer -> copy(hasMaskOpening = false)
    else -> relayered { it.takeIf { own -> own != layer } }
}
