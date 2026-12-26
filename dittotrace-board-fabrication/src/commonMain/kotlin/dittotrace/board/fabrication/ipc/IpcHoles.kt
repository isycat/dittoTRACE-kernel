package dittotrace.board.fabrication.ipc

import dittotrace.board.Drill
import dittotrace.board.HoleMouth
import dittotrace.board.Pad
import dittotrace.board.fabrication.DrillSpan
import dittotrace.board.fabrication.Hole
import dittotrace.board.fabrication.Holes
import dittotrace.board.fabrication.Plating
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ViaItem
import dittotrace.geometry.Angle
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.normalized
import dittotrace.model.Layer
import dittotrace.model.copperStack

/** The holes and slots of the board, and what is done with them after they are drilled. */
internal class IpcHoles(
    private val desk: IpcDesk,
    private val pads: IpcPads,
    private val shapes: IpcShapes,
    private val nets: IpcNetNames,
) {
    private val measure = desk.measure
    private val round = LinkedHashMap<DrillSpan, List<Hole>>()
    private val slots = LinkedHashMap<DrillSpan, List<Hole>>()
    private val treated = HashMap<TreatedPlace, MutableList<ViaItem>>()
    private val widenings = HashMap<String, List<String>>()
    private val mouths = HashMap<Pair<Boolean, HoleMouth>, String>()

    init {
        if (IpcSection.HOLES in desk.plan) {
            val holes = Holes(desk.facts)
            for (span in holes.spans.filter { !it.isWidening }) {
                val (long, short) = holes.tools(span, Plating.BOTH).flatMap { it.holes }.partition { it.isSlot }
                if (short.isNotEmpty()) round[span] = short
                if (long.isNotEmpty()) slots[span] = long
            }
        }
        if (IpcSection.OTHER_LAYERS in desk.plan) {
            desk.facts.view.forEach { via ->
                if (via is ViaItem) treatedPlaces(via, desk.board.setup.vias).forEach { treated.getOrPut(it) { ArrayList() } += via }
            }
        }
    }

    /** Lists the layers that stand for drilling, for milling, and for what is done with vias. */
    fun addLayers(data: IpcNode) {
        for (span in round.keys) data.addSpan(span, "DRILL", "DRILL")
        for (span in slots.keys) data.addSpan(span, "SLOT", "ROUT")
        for (place in treated.keys.sorted()) {
            val node = data.add("Layer", "layerFunction" to place.treatment.function, "polarity" to "POSITIVE", "name" to place.name(desk))
            if (place.last == null) {
                node.set("side", if (place.first == Layer.FRONT_COPPER) "TOP" else "BOTTOM")
            } else {
                node.set("side", side(place.first.isOuterCopper, place.last.isOuterCopper)).addSpan(place.first, place.last)
            }
        }
    }

    private fun side(startsOutside: Boolean, endsOutside: Boolean) = when {
        startsOutside && endsOutside -> "ALL"
        startsOutside -> "TOP"
        endsOutside -> "BOTTOM"
        else -> "INTERNAL"
    }

    private fun IpcNode.addSpan(span: DrillSpan, kind: String, function: String) {
        val name = desk.spanName(span.top, span.bottom, kind)
        add("Layer", "name" to name, "layerFunction" to function, "polarity" to "POSITIVE", "side" to "ALL").addSpan(span.top, span.bottom)
    }

    private fun IpcNode.addSpan(first: Layer, last: Layer) = add(
        "Span",
        "fromLayer" to desk.layerName(first),
        "toLayer" to desk.layerName(last),
    )

    /** Lists all holes and slots. What is said of them in general goes to the [header] of the file. */
    fun addFeatures(step: IpcNode, header: IpcNode) {
        var number = 0
        for ((span, holes) in round) {
            val layer = step.add("LayerFeature", "layerRef" to desk.spanName(span.top, span.bottom, "DRILL"))
            for (hole in holes) layer.children += round(hole, "H${++number}", header)
        }
        number = 0
        for ((span, holes) in slots) {
            val layer = step.add("LayerFeature", "layerRef" to desk.spanName(span.top, span.bottom, "SLOT"))
            for (hole in holes) layer.children += slot(hole, "SLOT${++number}", header)
        }
    }

    private fun IpcNode.on(item: PlacedItem) = if (item.net > 0) set("net", nets.of(item.net)) else this

    private fun round(hole: Hole, name: String, header: IpcNode): IpcNode {
        val item = hole.item
        val stack = if (item is PadItem) pads.stackOf(item) else pads.stackOf(item as ViaItem)
        val plating = when {
            item is ViaItem -> "VIA"
            isPlated(item) -> "PLATED"
            else -> "NONPLATED"
        }
        val set = IpcNode("Set")
        if (desk.plan.linksPadStacks) set.set("geometry", stack)
        val node = set.on(item).add("Hole", "name" to name, "diameter" to measure.length(hole.diameter), "platingStatus" to plating)
        with(pads) { node.tolerance(hole.isPlated, hole.diameter) }.at(hole.at, measure)
        for (spec in widenings.getOrPut(stack) { widening(stack, header) }) node.add("SpecRef", "id" to spec)
        node.addMouths(hole, header)
        return set
    }

    private fun isPlated(item: PlacedItem) = (item.item as? Pad)?.kind == Pad.Kind.PLATED_HOLE

    private fun slot(hole: Hole, name: String, header: IpcNode): IpcNode {
        val pad = hole.item as PadItem
        val set = IpcNode("Set").on(pad)
        val node = set.add("SlotCavity", "name" to name, "platingStatus" to if (isPlated(pad)) "PLATED" else "NONPLATED")
        with(pads) { node.tolerance(hole.isPlated, hole.diameter) }
        if (desk.options.isRevisionB) {
            shapes.outline(pad.placed.holeArea(0, desk.error, ErrorSide.INSIDE))?.let(node::add)
        } else {
            node.add(IpcNode("Location").at(hole.at, measure))
            val isUpright = hole.size.y > hole.size.x
            val angle = (if (isUpright) hole.angle + Angle.QUARTER else hole.angle).normalized()
            if (!angle.isZero) node.add("Xform", "rotation" to measure.number(angle.degrees))
            val length = maxOf(hole.size.x, hole.size.y)
            node.add("Oval", "width" to measure.length(length), "height" to measure.length(hole.diameter))
        }
        set.addMouths(hole, header)
        return set
    }

    /** What the holes of the pad stack called [name] are widened by, from one side and from the other. */
    private fun widening(name: String, header: IpcNode): List<String> {
        val stack = pads.widened[name] ?: return emptyList()
        val number = widenings.count { it.value.isNotEmpty() } + 1
        return listOf(stack.secondDrill to "A", stack.thirdDrill to "B").mapNotNull { (drill, side) ->
            if (drill == null || !isMade(drill)) return@mapNotNull null
            "BD_$number$side".also { header.add("Spec", "name" to it).describe(drill) }
        }
    }

    private fun isMade(drill: Drill) =
        drill.first in desk.board.layers.enabled && drill.last in desk.board.layers.enabled && (drill.size.x > 0 || drill.size.y > 0)

    private fun IpcNode.describe(drill: Drill) {
        val copper = desk.board.layers.enabled.copperStack()
        val last = copper.indexOf(drill.last)
        val kept = when (drill.first) {
            Layer.FRONT_COPPER -> copper.getOrNull(last + 1)
            Layer.BACK_COPPER -> copper.getOrNull(last - 1)
            else -> null
        }
        fun tell(type: String) = add("Backdrill", "type" to type).add("Property")
        tell("START_LAYER").set("layerOrGroupRef", desk.layerName(drill.first))
        if (kept != null) tell("MUST_NOT_CUT_LAYER").set("layerOrGroupRef", desk.layerName(kept))
        val stub = if (kept == null) 0 else maxOf(0, desk.stackup.distance(drill.last, kept)) / 2
        tell("MAX_STUB_LENGTH").set("value", measure.length(stub)).set("unit", measure.shortUnit)
    }

    private fun IpcNode.addMouths(hole: Hole, header: IpcNode) {
        if (desk.options.isRevisionB) return
        for ((mouth, isFront) in listOf(hole.frontMouth to true, hole.backMouth to false)) {
            if (mouth == null || mouth.size <= 0) continue
            // Only a cone has an angle, and only a straight hole a depth.
            val shape = if (mouth.isCone) mouth.copy(depth = 0) else mouth.copy(tenthDegrees = 0)
            val name = mouths.getOrPut(isFront to shape) {
                val name = (if (shape.isCone) "CSK_" else "CBORE_") + (mouths.size + 1)
                header.add("Spec", "name" to name).describe(shape, isFront)
                name
            }
            add("SpecRef", "id" to name)
        }
    }

    private fun IpcNode.describe(mouth: HoleMouth, isFront: Boolean) {
        fun tell(type: String, value: String, unit: String) =
            add("SecondaryDrill", "type" to type).add("Property", "value" to value, "unit" to unit)
        tell("MAJOR_DIAMETER", measure.length(mouth.size), measure.shortUnit)
        if (mouth.depth > 0) tell("DEPTH", measure.length(mouth.depth), measure.shortUnit)
        if (mouth.tenthDegrees > 0) tell("ANGLE", measure.number(mouth.tenthDegrees / TENTHS), "DEGREES")
        add("SecondaryDrill", "type" to "SIDE").add("Property", "text" to if (isFront) "TOP" else "BOTTOM")
        if (mouth.depth > 0 || mouth.tenthDegrees > 0) return
        add("SecondaryDrill", "type" to "OTHER", "comment" to if (mouth.isCone) "COUNTERSINK" else "COUNTERBORE")
    }

    /** Lists the vias that something is done with, by what that is. */
    fun addTreatments(step: IpcNode) {
        for (place in treated.keys.sorted()) {
            val set = step.add("LayerFeature", "layerRef" to place.name(desk)).add("Set")
            for (via in treated.getValue(place)) pads.placed(via, place)?.let(set::add)
        }
    }

    private companion object {
        const val TENTHS = 10.0
    }
}
