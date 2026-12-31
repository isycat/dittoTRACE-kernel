package dittotrace.board.rules

import dittotrace.board.BoardShape
import dittotrace.board.ItemKey
import dittotrace.board.shape
import dittotrace.board.tieGroups
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.geometry.Point
import dittotrace.geometry.collides
import dittotrace.model.Layer
import dittotrace.model.LayerSet

/** Whether this is a part of a net tie, and [place] within [reach] of one of the tied pads there that has [net]. */
fun PlacedItem.isTiedTo(net: Int, layer: Layer, place: Point, reach: Int): Boolean {
    val footprint = parent?.takeIf { it.item.isNetTie } ?: return false
    val groups = footprint.item.tieGroups()
    return footprint.pads.any { it.item.number in groups && it.net == net && it.shape(layer).collides(place, reach) }
}

/** The nets that each pad and each copper shape of a net tie is joined to. */
internal fun tiedNets(footprint: FootprintItem, enabled: LayerSet): Map<ItemKey, Set<Int>> {
    val groups = footprint.item.tieGroups()
    val nets = HashMap<ItemKey, MutableSet<Int>>()
    val shapes = footprint.parts.filter { it.item is BoardShape }
    val byGroup = footprint.parts.filterIsInstance<PadItem>().groupBy { groups[it.item.number] }
    for ((group, pads) in byGroup) {
        if (group == null || pads.size < 2) continue
        val all = pads.mapTo(HashSet()) { it.net }
        for (pad in pads) {
            nets[pad.key] = all
            shapes.filter { pad.touches(it, enabled) }.forEach { nets.getOrPut(it.key, ::HashSet) += all }
        }
    }
    return nets
}

private fun PadItem.touches(shape: PlacedItem, enabled: LayerSet): Boolean =
    (shape.layers and enabled and LayerSet.ALL_COPPER).any { layer ->
        val copper = shape.shape(layer)
        copper != null && placed.shape(layer).collides(copper, 0, null)
    }
