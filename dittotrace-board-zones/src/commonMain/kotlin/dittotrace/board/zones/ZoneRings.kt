package dittotrace.board.zones

import dittotrace.board.Board
import dittotrace.board.ItemKey
import dittotrace.board.Pad
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.UnusedRings
import dittotrace.board.clearedWidth
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.connectivity.Node
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.RowIndex
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import kotlin.math.max
import kotlin.math.min

/** The copper of a pad or via on all layers. */
internal val PlacedItem.stack: PadStack get() = if (this is ViaItem) item.stack else (this as PadItem).item.stack

internal val PlacedItem.place: Point get() = if (this is ViaItem) item.at else (this as PadItem).placed.at

/** Tells which of [zones] lie over the middle of a hole. */
private class ZonesOver(private val zones: List<ZoneItem>) {
    private val indexes = zones.map { lazy { RowIndex(it.outline) } }

    inline fun cover(hole: PlacedItem, layer: Layer, accuracy: Int, isOfInterest: (ZoneItem) -> Boolean): Boolean {
        for ((i, zone) in zones.withIndex()) {
            val isNear = layer in zone.layers && zone.box.intersects(hole.box)
            if (isNear && isOfInterest(zone) && indexes[i].value.contains(hole.place, accuracy)) return true
        }
        return false
    }
}

/** Which holes have a ring on which layers, where that depends on whether a zone joins them there. */
internal class ZoneRings(private val board: Board, private val connectivity: Connectivity, val joined: Map<ItemKey, LayerSet>) {
    /** Whether zones pass the hole of [item] on [layer] without joining it, as it is left without a ring for them. */
    fun isPassed(item: PlacedItem, layer: Layer): Boolean =
        item.stack.isRingOptional(layer) && layer in item.layers && joined[item.key]?.contains(layer) != true

    fun isCleared(item: PlacedItem, layer: Layer): Boolean = item.stack.clearedWidth(layer, board) > 0

    /** Whether there can be a ring on [layer], if something joins it. */
    fun canHaveRing(item: PlacedItem, layer: Layer): Boolean = hasRing(item, layer) { true }

    fun hasRing(item: PlacedItem, layer: Layer): Boolean = hasRing(item, layer) {
        joined[item.key]?.contains(layer) == true || connectivity.isJoined(item.key, layer) { it !is Node.Island && it !is Node.ShapeNode }
    }

    private inline fun hasRing(item: PlacedItem, layer: Layer, isJoined: () -> Boolean): Boolean = when {
        layer !in item.layers -> false
        item is PadItem && item.item.kind != Pad.Kind.PLATED_HOLE -> item.item.kind != Pad.Kind.HOLE || !item.item.isAllHole(layer)
        !item.stack.isRingOptional(layer) -> true
        item.stack.unusedRings == UnusedRings.ONLY_ENDS -> false
        else -> isJoined()
    }

    private fun Pad.isAllHole(layer: Layer): Boolean {
        val shape = stack.shape(layer)
        val drill = stack.drill ?: return false
        if (shape.offset != Point.ZERO || drill.size.x < shape.size.x) return false
        return if (drill.isSlot) shape.kind == PadShape.Kind.OVAL && drill.size.y >= shape.size.y else shape.kind == PadShape.Kind.CIRCLE
    }

    /** This without the rings that the fills on [filled] do not reach. */
    fun reached(items: List<PlacedItem>, filled: (net: Int, layer: Layer) -> List<PolygonSet>): Map<ItemKey, LayerSet> {
        val indexes = HashMap<PolygonSet, RowIndex>()
        return items.associate { item ->
            val kept = joined[item.key].orEmpty().filter { layer ->
                val reach = reach(item, layer)
                filled(item.net, layer).any { fill ->
                    item.place in fill.box.inflated(reach) && indexes.getOrPut(fill) { RowIndex(fill) }.contains(item.place, reach)
                }
            }
            item.key to LayerSet.of(kept)
        }
    }

    private fun LayerSet?.orEmpty() = this ?: LayerSet.NONE

    private fun reach(item: PlacedItem, layer: Layer): Int {
        if (item is ViaItem) return max(item.item.drill, item.item.width(layer)) / 2
        val drill = item.stack.drill?.size?.let { min(it.x, it.y) / 2 } ?: 0
        return max(drill, (item as PadItem).placed.size(layer).let { min(it.x, it.y) } / 2)
    }

    companion object {
        /** Takes the rings that a zone of the same net would reach over the middle of the hole. */
        fun of(board: Board, connectivity: Connectivity, holes: List<PlacedItem>, zones: List<ZoneItem>): ZoneRings {
            val whole = zones.filter { it.hasArea }
            val barring = ZonesOver(whole.filter { it.item.rule?.forbidsFills == true })
            val filled = ZonesOver(whole.filter { it.item.rule == null })
            val copper = LayerSet.ALL_COPPER and board.layers.enabled
            val joined = holes.associate { item ->
                val isAtEnd = item is ViaItem && item.stack.unusedRings == UnusedRings.ONLY_ENDS
                val accuracy = if (item is ViaItem) item.item.drill / 2 + 1 else 0
                val optional = (item.layers and copper).filter { !isAtEnd && item.stack.isRingOptional(it) }
                item.key to LayerSet.of(
                    optional.filter { layer ->
                        !barring.cover(item, layer, 0) { true } &&
                            filled.cover(item, layer, accuracy) { it.net == item.net }
                    },
                )
            }
            return ZoneRings(board, connectivity, joined)
        }
    }
}

/** Whether the outline of a zone has the corners it takes to have an inside. */
internal val ZoneItem.hasArea: Boolean get() = outline.cornerCount > 2
