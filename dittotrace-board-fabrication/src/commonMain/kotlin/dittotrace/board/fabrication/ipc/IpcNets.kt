package dittotrace.board.fabrication.ipc

import dittotrace.board.rules.drill
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.geometry.Point
import dittotrace.model.Layer

/** The nets of the board: which pins they join, and where a probe can touch them. */
internal class IpcNets(
    private val desk: IpcDesk,
    private val shapes: IpcShapes,
    private val nets: IpcNetNames,
    private val names: IpcPartNames,
) {
    fun addLogical(step: IpcNode) {
        val pins = HashMap<Int, MutableList<Pair<FootprintItem, PadItem>>>()
        for (part in desk.footprints) for (pad in part.pads) if (pad.net > 0) pins.getOrPut(pad.net) { ArrayList() } += part to pad
        for (net in pins.keys.sorted()) {
            val node = step.add("LogicalNet", "name" to nets.of(net))
            for ((part, pad) in pins.getValue(net)) {
                val pin = node.add("PinRef")
                if (desk.plan.linksPins) pin.set("componentRef", names.of(part))
                pin.set("pin", desk.pinName(pad.item, pad.key.index))
            }
        }
    }

    fun addPhysical(step: IpcNode) {
        val points = HashMap<Int, MutableList<PlacedItem>>()
        val ends = HashMap<Pair<Int, Point>, Int>()
        val vias = ArrayList<ViaItem>()
        fun reach(item: PlacedItem) {
            if (item.net > 0 && (Layer.FRONT_COPPER in item.layers || Layer.BACK_COPPER in item.layers)) {
                points.getOrPut(item.net) { ArrayList() } += item
            }
        }
        desk.facts.view.forEach { item ->
            when (item) {
                is ViaItem -> vias += item
                is TrackItem -> for (end in setOf(item.item.start, item.item.end)) ends[item.net to end] = (ends[item.net to end] ?: 0) + 1
                is PadItem -> reach(item)
                else -> Unit
            }
        }
        vias.forEach(::reach)
        if (points.isEmpty()) return
        val group = step.add("PhyNetGroup", "name" to "NETS")
        for (net in points.keys.sorted()) {
            val node = group.add("PhyNet", "name" to nets.of(net, "_PHY"))
            for (item in points.getValue(net)) node.add(point(item, item is ViaItem && (ends[net to item.item.at] ?: 0) < 2))
        }
    }

    private fun point(item: PlacedItem, isEnd: Boolean): IpcNode {
        val isFront = Layer.FRONT_COPPER in item.layers
        val isBack = Layer.BACK_COPPER in item.layers
        val layer = if (isFront) Layer.FRONT_COPPER else Layer.BACK_COPPER
        val at = if (item is PadItem) item.placed.at else (item as ViaItem).item.at
        val node = IpcNode("PhyNetPoint").at(at, desk.measure).set("layerRef", desk.layerNames.getValue(layer))
        if (isFront && isBack) node.set("secondaryLayerRef", desk.layerNames.getValue(Layer.BACK_COPPER))
        node.set("netNode", if (isEnd) "END" else "MIDDLE")
        node.set("exposure", exposure(!isFront || Layer.FRONT_MASK in item.layers, !isBack || Layer.BACK_MASK in item.layers))
        if (item is ViaItem) node.set("via", "true")
        val shape = if (item is PadItem) shapes.pad(item.placed, layer) else shapes.disc((item as ViaItem).item.width(layer))
        // A pad without a size still is a point that a probe can go for.
        node.add(shape ?: shapes.disc(if (item is ViaItem) desk.facts.drill(item) else 1) ?: IpcNode("Circle").set("diameter", "0.0"))
        return node
    }

    private fun exposure(isFrontOpen: Boolean, isBackOpen: Boolean) = when {
        isFrontOpen && isBackOpen -> "EXPOSED"
        isBackOpen -> "COVERED_PRIMARY"
        isFrontOpen -> "COVERED_SECONDARY"
        else -> "COVERED"
    }
}
