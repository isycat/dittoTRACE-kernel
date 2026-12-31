package dittotrace.board.fabrication.ipc

import dittotrace.board.AlignmentTarget
import dittotrace.board.Barcode
import dittotrace.board.BoardPicture
import dittotrace.board.BoardShape
import dittotrace.board.BoardTable
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Dimension
import dittotrace.board.ItemKey
import dittotrace.board.TrackArc
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.GraphicForm
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.geometry.Point
import dittotrace.geometry.toReal
import dittotrace.model.Layer

/** All that is on the layers of the board, net by net. */
internal class IpcFeatures(
    private val desk: IpcDesk,
    private val shapes: IpcShapes,
    private val pads: IpcPads,
    private val nets: IpcNetNames,
    private val names: IpcPartNames,
) {
    private val measure = desk.measure
    private val drawings = IpcDrawings(desk, shapes)
    private val isRevisionB = desk.options.isRevisionB

    /** The items of each layer by net, those outside footprints first. */
    private val items = HashMap<Layer, HashMap<Int, ArrayList<PlacedItem>>>()

    init {
        desk.facts.view.forEach { item ->
            if (item is FootprintItem || (item is DrawnItem && !item.isVisible)) return@forEach
            for (layer in item.layers) {
                if (layer !in desk.board.layers.enabled || layer !in desk.plan) continue
                if ((item is PadItem || item is ViaItem) && !pads.isOn(item, layer)) continue
                items.getOrPut(layer) { HashMap() }.getOrPut(item.net) { ArrayList() } += item
            }
        }
    }

    fun addLayer(step: IpcNode, layer: Layer) {
        val byNet = items[layer] ?: return
        val node = IpcNode("LayerFeature").set("layerRef", desk.layerNames.getValue(layer))
        for (net in byNet.keys.sorted()) NetFeatures(node, layer, net).add(byNet.getValue(net).sortedWith(ORDER))
        if (node.children.isNotEmpty()) step.add(node)
    }

    /** What [net] has on a layer. All that needs no more said of it goes together. */
    private inner class NetFeatures(private val layerNode: IpcNode, private val layer: Layer, private val net: Int) {
        private val shared = ArrayList<IpcNode>()
        private val vias = ArrayList<IpcNode>()
        private val padNodes = ArrayList<IpcNode>()
        private val teardrops = ArrayList<IpcNode>()
        private val others = ArrayList<IpcNode>()

        fun add(items: List<PlacedItem>) {
            for (item in items) {
                when (item) {
                    is TrackItem -> shared += track(item)
                    is ViaItem -> pads.placed(item, layer)?.let(vias::add)
                    is ZoneItem -> addZone(item)
                    is DrawnItem -> addDrawing(item)
                    is PadItem -> pads.placed(item, layer)?.let { padNodes += it.withPin(item) }
                    is FootprintItem -> Unit
                }
            }
            val first = onNet(IpcNode("Set"), layer.isCopper)
            if (vias.isNotEmpty()) first.set("padUsage", "VIA")
            shapes.together(shared)?.let { first.add("Features").add(it) }
            first.children += vias.ifEmpty { padNodes }
            if (first.children.isNotEmpty()) layerNode.add(first)
            if (vias.isNotEmpty() && padNodes.isNotEmpty()) layerNode.add(onNet(IpcNode("Set"))).children += padNodes
            shapes.together(teardrops)?.let { layerNode.add(onNet(IpcNode("Set").set("geometryUsage", "TEARDROP"))).addFeature(it) }
            layerNode.children += others
        }

        private fun onNet(set: IpcNode, isNamed: Boolean = true) = if (isNamed && net > 0) set.set("net", nets.of(net)) else set

        private fun IpcNode.addFeature(feature: IpcNode, at: Point = Point.ZERO) {
            val node = add("Features")
            node.add(IpcNode("Location").at(at, measure))
            node.add(feature)
        }

        private fun IpcNode.withPin(pad: PadItem): IpcNode {
            val part = pad.parent ?: return this
            val pin = add("PinRef")
            if (desk.plan.linksPins) pin.set("componentRef", names.of(part))
            pin.set("pin", desk.pinName(pad.item, pad.key.index))
            return this
        }

        private fun track(track: TrackItem): List<IpcNode> {
            val own = track.item
            val width = own.width + if (layer.isSolderMask) 2 * desk.margins.mask(track, layer) else 0
            val isStraight = own !is TrackArc || isTiny(own)
            val figure = if (isStraight) {
                Figure.Segment(
                    own.start,
                    own.end,
                )
            } else {
                Figure.Arc.through(own.start, (own as TrackArc).mid, own.end)
            }
            return drawings.lines(Graphic(figure, Stroke(width)))
        }

        private fun isTiny(arc: TrackArc) =
            (arc.mid - arc.start).toReal().length < LEAST_ARC && (arc.mid - arc.end).toReal().length < LEAST_ARC

        private fun addZone(zone: ZoneItem) {
            val area = zone.item.fills[layer]?.polygons ?: return
            val contours = shapes.contours(area)
            when {
                contours.isEmpty() -> Unit
                zone.item.teardrop != null && !isRevisionB -> teardrops += contours
                zone.parent == null -> shared += contours
                else -> others += onNet(IpcNode("Set"), layer.isCopper).of(zone).also { it.addFeature(shapes.together(contours)!!) }
            }
        }

        /** Says which part [item] belongs to. Revision B knows nothing of silkscreens on the side where a part is not. */
        private fun IpcNode.of(item: PlacedItem): IpcNode {
            val part = item.parent ?: return this
            val isOther = isRevisionB && layer == if (part.item.isOnBack) Layer.FRONT_SILK else Layer.BACK_SILK
            if (desk.plan.linksDrawings && !isOther) set("componentRef", names.of(part))
            return this
        }

        private fun addDrawing(item: DrawnItem) {
            val form = item.form
            val words = item.words
            when {
                form is GraphicForm -> addShape(item, form.graphic)
                words != null -> drawings.of(item)?.let { drawing ->
                    val set = usedFor("TEXT").of(item)
                    set.add("NonstandardAttribute", "name" to "TEXT", "value" to words, "type" to "STRING")
                    set.addFeature(drawing.node, drawing.at)
                    others += set
                }
                else -> drawings.of(item)?.let { others += usedFor("GRAPHIC").of(item).also { set -> set.addFeature(it.node, it.at) } }
            }
        }

        private fun usedFor(purpose: String) = IpcNode("Set").also { if (!isRevisionB) it.set("geometryUsage", purpose) }

        private fun addShape(item: DrawnItem, graphic: Graphic) {
            val shape = item.item as BoardShape
            val hasOpening = layer.isSolderMask && shape.hasMaskOpening && shape.layer.isOuterCopper
            val drawn = if (hasOpening) {
                graphic.opening(desk.margins.mask(item, layer), desk.error).mapNotNull { drawings.graphic(it) }
            } else {
                listOfNotNull(drawings.of(item))
            }
            for (drawing in drawn) {
                if (item.parent != null) {
                    others += usedFor("GRAPHIC").of(item).also { it.addFeature(drawing.node, drawing.at) }
                } else if (drawing.node.name == "UserPrimitiveRef") {
                    others += onNet(IpcNode("Set"), layer.isCopper).also { it.addFeature(drawing.node, drawing.at) }
                } else {
                    shared += if (drawing.node.name == "UserSpecial") drawing.node.children else listOf(drawing.node)
                }
            }
        }
    }

    private companion object {
        /** Arcs whose middle is closer than this to both ends have no centre to speak of. */
        const val LEAST_ARC = 10.0

        /** What comes first of things that are on the same net and in the same footprint. */
        val ORDER = compareBy<PlacedItem> { it.parent != null }.thenBy { it.parent?.item?.id }.thenBy(::rank)

        private fun rank(item: PlacedItem): Int = KINDS.indexOfFirst { it(item) }

        private val KINDS = listOf<(PlacedItem) -> Boolean>(
            { it is PadItem },
            { it.item is BoardShape },
            { it.item is BoardPicture },
            { it.key.part == ItemKey.Part.FIELD },
            { it.item is BoardText },
            { it.item is BoardTextBox },
            { it.item is BoardTable },
            { it is TrackItem && it.item !is TrackArc },
            { it is ViaItem },
            { it is TrackItem },
            { it.item is Dimension },
            { it.item is Barcode },
            { it.item is AlignmentTarget },
            { true },
        )
    }
}
