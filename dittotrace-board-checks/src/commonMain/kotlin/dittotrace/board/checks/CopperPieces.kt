package dittotrace.board.checks

import dittotrace.board.ItemKey
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.Contact
import dittotrace.geometry.collides
import dittotrace.model.Layer

/** Items whose copper on [layer] hangs together, or lies near each other, in the order of their keys. */
internal class CopperPiece(val layer: Layer, val items: List<PlacedItem>) {
    /** Names the piece, for as long as none of its items is changed. */
    val key: ItemKey get() = items[0].key
}

/** Finds the pieces of the copper on [layer], of things nearer than [reach]. Things of other nets are apart where it is done [byNet]. */
internal class CopperPieces(private val scope: CheckScope, private val layer: Layer, private val byNet: Boolean, private val reach: Int) {
    private val contact = Contact()
    private val seen = HashSet<ItemKey>()

    /** The pieces that [seeds] are in, but for those that were found before. */
    fun around(seeds: List<PlacedItem>): List<CopperPiece> = seeds.mapNotNull { if (isMeant(it) && seen.add(it.key)) pieceOf(it) else null }

    private fun pieceOf(seed: PlacedItem): CopperPiece {
        val items = arrayListOf(seed)
        var next = 0
        while (next < items.size) {
            val item = items[next++]
            scope.view.forEach(layer, item.box.inflated(reach)) { other ->
                val isNew = isMeant(other) && (!byNet || other.net == seed.net) && other.key !in seen && areJoined(item, other)
                if (isNew) {
                    seen += other.key
                    items += other
                }
            }
        }
        items.sortBy { it.key }
        return CopperPiece(layer, items)
    }

    private fun isMeant(item: PlacedItem): Boolean = when (item) {
        is FootprintItem -> false
        is ZoneItem -> layer in item.item.fills
        else -> layer in item.layers
    }

    private fun areJoined(a: PlacedItem, b: PlacedItem): Boolean {
        val fillA = (a as? ZoneItem)?.let { scope.fill(it, layer) }
        val fillB = (b as? ZoneItem)?.let { scope.fill(it, layer) }
        return when {
            fillA != null && fillB != null -> fillA.collides(fillB, reach, contact)
            fillA != null -> b.shape(layer)?.let { fillA.collides(it, reach, contact) } == true
            fillB != null -> a.shape(layer)?.let { fillB.collides(it, reach, contact) } == true
            else -> {
                val shape = b.shape(layer)
                shape != null && a.shape(layer)?.collides(shape, reach, contact) == true
            }
        }
    }
}
