package dittotrace.board.editing

import dittotrace.board.Board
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
        val left = when {
            item is Footprint || (item is Via && item.kind == Via.Kind.THROUGH) || layer !in item.layers -> item
            item is Track && item.layer != layer -> item.withMask(false, item.maskMargin)
            item is BoardShape && item.layer != layer -> item.copy(hasMaskOpening = false)
            else -> item.relayered { it.takeIf { it != layer } }
        }
        if (left == null) {
            remove(handle)
        } else if (left !== item) {
            set(handle, left)
        }
    }
}
