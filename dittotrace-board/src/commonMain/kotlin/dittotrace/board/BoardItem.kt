package dittotrace.board

import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid

/** Something on a board or in a footprint. What is in a footprint has its places in the frame of that. */
sealed interface BoardItem {
    val id: Uuid
    val isLocked: Boolean

    /** What users have noted on the item. */
    val properties: Map<String, String>

    /** The layers the item is on. */
    val layers: LayerSet
}

/** An item that is on one layer. */
sealed interface LayerItem : BoardItem {
    val layer: Layer
    override val layers: LayerSet get() = LayerSet.of(layer)
}

/** Something that is part of a net. */
sealed interface NetItem : BoardItem {
    /** The handle of the net in [Board.nets]. */
    val net: Int
}

/** What is drawn on a board or a footprint and carries no current of its own. */
sealed interface BoardDrawing : BoardItem
