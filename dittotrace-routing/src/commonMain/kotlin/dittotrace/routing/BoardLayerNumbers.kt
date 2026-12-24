package dittotrace.routing

import dittotrace.model.Layer

/** Counts the copper layers of a board that has [count] of them from the front, as the router does. */
class BoardLayerNumbers(val count: Int) {
    val all: LayerRange = LayerRange.of(0, count - 1)

    fun number(layer: Layer): Int = when (layer) {
        Layer.FRONT_COPPER -> 0
        Layer.BACK_COPPER -> count - 1
        else -> layer.copperOrdinal
    }

    /** The layer of the board, or [Layer.UNDEFINED] where it has none of that [number]. */
    fun layer(number: Int): Layer = when (number) {
        !in 0 until count -> Layer.UNDEFINED
        0 -> Layer.FRONT_COPPER
        count - 1 -> Layer.BACK_COPPER
        else -> Layer.inner(number)
    }

    fun range(first: Layer, last: Layer): LayerRange = LayerRange.of(number(first), number(last))
}
