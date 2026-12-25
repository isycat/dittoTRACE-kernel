package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.LayerItem
import dittotrace.board.Pad
import dittotrace.board.PlacedPad
import dittotrace.board.TurnOver
import dittotrace.board.find
import dittotrace.board.flipped
import dittotrace.board.itemAt
import dittotrace.board.moved
import dittotrace.board.replace
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.geometry.Transform
import dittotrace.model.Layer

/**
 * The board with each of [items] at the place of the next, and the last at that of the first. Footprints also take the side and the
 * angle of each other, and drawn items of one kind the layer. Pads change places by the middles of their copper on [layer].
 */
fun Board.withSwapped(items: List<ItemKey>, layer: Layer = Layer.FRONT_COPPER): Board =
    items.zipWithNext().fold(this) { board, (a, b) -> board.withSwapped(a, b, layer) }

private fun Board.withSwapped(first: ItemKey, second: ItemKey, layer: Layer): Board {
    val a = items.find(first) ?: return this
    val b = items.find(second) ?: return this
    val from = middleOf(first, layer) ?: return this
    val to = middleOf(second, layer) ?: return this
    return withMoved(first, to - from).withMoved(second, from - to).edited {
        fun change(key: ItemKey, by: (BoardItem) -> BoardItem) = replace(key, by(checkNotNull(itemAt(key))))
        if (a is Footprint && b is Footprint) {
            change(first) { (it as Footprint).placedLike(b, layers.copperCount) }
            change(second) { (it as Footprint).placedLike(a, layers.copperCount) }
        } else if (a is LayerItem && b is LayerItem && a::class == b::class && a.layer != b.layer) {
            change(first) { it.withLayer(b.layer) }
            change(second) { it.withLayer(a.layer) }
        }
    }
}

private fun Board.middleOf(key: ItemKey, layer: Layer): Point? {
    val pad = items.find(key) as? Pad ?: return placeOf(key)
    return PlacedPad(pad, (items[key.handle] as? Footprint)?.transform ?: Transform()).center(layer)
}

/** This footprint where it is, on the side and at the angle of [other]. */
private fun Footprint.placedLike(other: Footprint, copperLayers: Int): Footprint {
    val turned = if (isOnBack == other.isOnBack) this else flipped(at, TurnOver(Flip.TOP_BOTTOM, copperLayers))
    return turned.copy(transform = turned.transform.copy(rotation = other.transform.rotation))
}
