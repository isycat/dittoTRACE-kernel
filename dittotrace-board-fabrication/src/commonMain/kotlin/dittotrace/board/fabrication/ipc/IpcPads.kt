package dittotrace.board.fabrication.ipc

import dittotrace.board.Drill
import dittotrace.board.ItemKey
import dittotrace.board.Pad
import dittotrace.board.PadStack
import dittotrace.board.ViaFinish
import dittotrace.board.fabrication.isCapped
import dittotrace.board.fabrication.isCovered
import dittotrace.board.fabrication.isFilled
import dittotrace.board.fabrication.isMasked
import dittotrace.board.fabrication.isOblong
import dittotrace.board.fabrication.isPlugged
import dittotrace.board.rules.drill
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ViaItem
import dittotrace.geometry.Point
import dittotrace.geometry.normalized
import dittotrace.model.Layer
import dittotrace.model.LayerSet

/** What is done with a via after it is drilled, in the order in which the file lists it. [isHole] says that only the hole is meant. */
internal enum class Treatment(val function: String, val isHole: Boolean, val spans: Boolean) {
    COVERING("COATINGNONCOND", isHole = false, spans = false),
    PLUGGING("HOLEFILL", isHole = true, spans = false),
    TENTING("COATINGNONCOND", isHole = false, spans = false),
    FILLING("HOLEFILL", isHole = true, spans = true),
    CAPPING("COATINGCOND", isHole = true, spans = true),
}

/** Where something is done with vias: on the side [first], or in holes from there to [last]. */
internal data class TreatedPlace(val treatment: Treatment, val first: Layer, val last: Layer?) : Comparable<TreatedPlace> {
    override fun compareTo(other: TreatedPlace): Int =
        compareValuesBy(this, other, { it.treatment }, { it.first }, { it.last ?: Layer.UNDEFINED })

    fun name(desk: IpcDesk): String =
        if (last == null) desk.layerName(first, treatment.name) else desk.spanName(first, last, treatment.name)
}

/** The places where something is done with [via], where [usual] is what is done with vias that do not say. */
internal fun treatedPlaces(via: ViaItem, usual: ViaFinish): List<TreatedPlace> = buildList {
    val own = via.item
    if (own.isFilled(usual)) add(TreatedPlace(Treatment.FILLING, own.first, own.last))
    if (own.isCapped(usual)) add(TreatedPlace(Treatment.CAPPING, own.first, own.last))
    for (side in listOf(own.first, own.last)) {
        if (!side.isOuterCopper) continue
        if (own.isPlugged(side, usual)) add(TreatedPlace(Treatment.PLUGGING, side, null))
        if (own.isCovered(side, usual)) add(TreatedPlace(Treatment.COVERING, side, null))
        if (own.isMasked(side, usual)) add(TreatedPlace(Treatment.TENTING, side, null))
    }
}

/** The pads and vias of the board as the file has them, and their pad stacks, each of which it has once. */
internal class IpcPads(private val desk: IpcDesk, private val shapes: IpcShapes) {
    private val board = desk.board
    private val measure = desk.measure
    private val names = HashMap<Any, String>()
    private val margins = HashMap<Pair<ItemKey, Layer>, Point>()

    /** The pad stacks that have a name so far. */
    val stacks = ArrayList<IpcNode>()

    /** What the pad stacks with these names are widened by after they are drilled. */
    val widened = LinkedHashMap<String, PadStack>()

    private data class PadKey(val stack: PadStack, val kind: Pad.Kind, val layers: LayerSet, val rings: LayerSet, val margins: List<Point>)

    private data class ViaKey(
        val stack: PadStack,
        val drill: Int,
        val rings: LayerSet,
        val margins: List<Int>,
        val places: List<TreatedPlace>,
    )

    fun margin(pad: PadItem, layer: Layer): Point = margins.getOrPut(pad.key to layer) { desk.margins.around(pad, layer) }

    /** Whether there is anything of [item], a pad or via, on [layer]. */
    fun isOn(item: PlacedItem, layer: Layer): Boolean = layer in item.layers && when {
        item is PadItem && item.item.kind == Pad.Kind.HOLE -> !layer.isCopper || !item.placed.isEatenByHole(layer)
        item is PadItem && item.item.kind != Pad.Kind.PLATED_HOLE -> true
        else -> !layer.isCopper || desk.facts.connectivity.value.hasRing(item.key, layer)
    }

    private fun rings(item: PlacedItem) = LayerSet.of(item.layers.filter { isOn(item, it) })

    /** The name of the pad stack of [pad]. */
    fun stackOf(pad: PadItem): String {
        val own = pad.item
        val sided = SIDED.filter { it in pad.layers }.map { margin(pad, it) }
        return names.getOrPut(PadKey(own.stack, own.kind, own.layers, rings(pad), sided)) { add(own.stack) { describe(it, pad) } }
    }

    /** The name of the pad stack of [via]. */
    fun stackOf(via: ViaItem): String {
        val drill = desk.facts.drill(via)
        val sided = MASKS.filter { it in via.layers }.map { desk.margins.mask(via, it) }
        val places = treatedPlaces(via, board.setup.vias)
        return names.getOrPut(ViaKey(via.item.stack, drill, rings(via), sided, places)) {
            add(via.item.stack) { describe(it, via, places) }
        }
    }

    private fun add(stack: PadStack, describe: (IpcNode) -> Unit): String {
        val name = "PADSTACK_${names.size + 1}"
        val node = IpcNode("PadStackDef").set("name", name)
        if (IpcSection.PAD_STACKS in desk.plan) stacks += node
        if (stack.secondDrill != null || stack.thirdDrill != null) widened[name] = stack
        describe(node)
        return name
    }

    private fun describe(node: IpcNode, pad: PadItem) {
        val own = pad.item
        val drill = own.stack.drill
        val isPlated = own.kind == Pad.Kind.PLATED_HOLE
        if (drill != null && !drill.isOblong) {
            val diameter = drill.narrowest
            node.add("PadstackHoleDef")
                .set("name", (if (isPlated) "PTH" else "NPTH") + "${drill.size.x}_${drill.size.y}")
                .set("diameter", measure.length(diameter)).set("platingStatus", if (isPlated) "PLATED" else "NONPLATED")
                .tolerance(isPlated, diameter).at(Point.ZERO, measure)
        }
        for (layer in own.layers) {
            if (layer !in board.layers.enabled || layer !in desk.plan) continue
            val shape = if (isOn(pad, layer)) shapes.pad(pad.placed, layer, margin(pad, layer)) else shapes.disc(drill?.narrowest ?: 0)
            if (shape != null) node.addPad(desk.layerNames.getValue(layer), own.stack.shape(layer).offset, shape)
        }
    }

    private fun IpcNode.addPad(layer: String, at: Point, shape: IpcNode) {
        val pad = add("PadstackPadDef", "layerRef" to layer, "padUse" to "REGULAR")
        pad.add(IpcNode("Location").at(at, measure))
        pad.add(shape)
    }

    fun IpcNode.tolerance(isPlated: Boolean, diameter: Int): IpcNode {
        val tolerance = board.setup.drillSymbols.tolerance(isPlated, diameter)
        return set("plusTol", measure.length(tolerance?.plus ?: 0)).set("minusTol", measure.length(tolerance?.minus ?: 0))
    }

    private fun describe(node: IpcNode, via: ViaItem, places: List<TreatedPlace>) {
        val drill = desk.facts.drill(via)
        node.add("PadstackHoleDef").set("name", "PH$drill").set("diameter", measure.length(drill)).set("platingStatus", "VIA")
            .tolerance(isPlated = true, drill).at(Point.ZERO, measure)
        for (layer in via.layers) {
            if (!isOn(via, layer) || layer !in board.layers.enabled || layer !in desk.plan) continue
            shapes.disc(width(via, layer))?.let { node.addPad(desk.layerNames.getValue(layer), Point.ZERO, it) }
        }
        if (IpcSection.OTHER_LAYERS !in desk.plan) return
        for (place in places) shapes.disc(width(via, place))?.let { node.addPad(place.name(desk), Point.ZERO, it) }
    }

    /** How wide [via] is on [layer]. */
    private fun width(via: ViaItem, layer: Layer) = via.item.width(layer) + if (layer.isSolderMask) 2 * desk.margins.mask(via, layer) else 0

    private fun width(via: ViaItem, place: TreatedPlace) =
        if (place.treatment.isHole) desk.facts.drill(via) else via.item.width(place.first)

    /** [pad] where it is on [layer], or null where nothing of it is there. */
    fun placed(pad: PadItem, layer: Layer): IpcNode? {
        val shape = shapes.pad(pad.placed, layer, margin(pad, layer)) ?: return null
        val node = IpcNode("Pad").stacked(stackOf(pad))
        if (!pad.placed.angle.isZero) node.add("Xform", "rotation" to measure.number(pad.placed.angle.normalized().degrees))
        node.add(IpcNode("Location").at(pad.placed.center(layer), measure))
        node.add(shape)
        return node
    }

    /** [via] where it is on [layer]. */
    fun placed(via: ViaItem, layer: Layer): IpcNode? = placed(via, width(via, layer))

    /** What is done with [via] at [place]. */
    fun placed(via: ViaItem, place: TreatedPlace): IpcNode? = placed(via, width(via, place))

    private fun placed(via: ViaItem, width: Int): IpcNode? {
        val shape = shapes.disc(width) ?: return null
        val node = IpcNode("Pad").stacked(stackOf(via))
        node.add(IpcNode("Location").at(via.item.at, measure))
        node.add(shape)
        return node
    }

    private fun IpcNode.stacked(name: String) = if (desk.plan.linksPadStacks) set("padstackDefRef", name) else this

    private companion object {
        val MASKS = listOf(Layer.FRONT_MASK, Layer.BACK_MASK)
        val SIDED = MASKS + Layer.FRONT_PASTE + Layer.BACK_PASTE
    }
}

internal val Drill.narrowest: Int get() = if (size.y > 0) minOf(size.x, size.y) else size.x
