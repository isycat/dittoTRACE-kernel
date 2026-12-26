package dittotrace.board.fabrication

import dittotrace.board.rules.drill
import dittotrace.board.view.PadItem
import dittotrace.board.view.ViaItem
import dittotrace.gerber.ApertureFunction
import dittotrace.gerber.FlashedShape
import dittotrace.gerber.GerberFormat
import dittotrace.gerber.GerberWriter
import dittotrace.gerber.ItemAttributes
import dittotrace.gerber.segment
import dittotrace.model.Layer

/** What the holes of this kind are for, as drill files say it. */
internal val HoleKind.function: ApertureFunction get() = when (this) {
    HoleKind.VIA, HoleKind.SHORT_VIA -> ApertureFunction.VIA_DRILL
    HoleKind.WIDENED_VIA, HoleKind.WIDENED_PAD -> ApertureFunction.BACK_DRILL
    HoleKind.PAD -> ApertureFunction.COMPONENT_DRILL
    HoleKind.CASTELLATED -> ApertureFunction.CASTELLATED_DRILL
    HoleKind.PRESS_FIT -> ApertureFunction.PRESS_FIT_DRILL
    HoleKind.MECHANICAL -> ApertureFunction.MECHANICAL_DRILL
}

/** Drill files in the Gerber format, and those that say how vias are filled and closed. */
internal class GerberDrills(private val desk: DrillDesk) {
    private val header = headerAttributes(desk.facts, desk.stamp)
    private val usual = desk.facts.board.setup.vias

    fun files(): List<ExportedFile> = buildList {
        val vias = ArrayList<ViaItem>()
        for (set in desk.sets) {
            if (set.tools.isEmpty()) continue
            add(ExportedFile(desk.fileName(set.span, set.plating) + "-drl.gbr", drillFile(set)))
            if (set.plating == Plating.BARE || set.span.isWidening) continue
            val own = set.tools.flatMap { it.holes }.mapNotNull { it.item as? ViaItem }
            val span = desk.spanName(set.span)
            addTreated("filling-$span", "Filling", own, ::drill) { it.item.stack.isFilled ?: usual.isFilled }
            addTreated("capping-$span", "Capping", own, ::drill) { it.item.stack.isCapped ?: usual.isCapped }
            vias += own
        }
        addSide(Layer.BACK_COPPER, vias)
        addSide(Layer.FRONT_COPPER, vias)
    }

    private fun drill(via: ViaItem) = desk.facts.drill(via)

    /** What is done with vias on one side of the board. */
    private fun MutableList<ExportedFile>.addSide(side: Layer, vias: List<ViaItem>) {
        val isFront = side == Layer.FRONT_COPPER
        val word = layerWord(side)
        val name = if (isFront) "Front" else "Back"
        val here = vias.filter { (if (isFront) it.item.first else it.item.last) == side }
        fun finish(via: ViaItem) = if (isFront) via.item.stack.front else via.item.stack.back
        fun ring(via: ViaItem) = via.item.width(side)
        addTreated("covering-$word", "Covering-$name", here, ::ring) {
            finish(it).isCovered ?: if (isFront) usual.isFrontCovered else usual.isBackCovered
        }
        addTreated("plugging-$word", "Plugging-$name", here, ::drill) {
            finish(it).isPlugged ?: if (isFront) usual.isFrontPlugged else usual.isBackPlugged
        }
        if (!desk.options.listsMaskedVias) return
        addTreated("tenting-$word", "Tenting-$name", here, ::ring) {
            finish(it).hasMask ?: if (isFront) usual.hasFrontMask else usual.hasBackMask
        }
    }

    /** Adds a file with the vias that something [isDone] to, if there are any. */
    private fun MutableList<ExportedFile>.addTreated(
        name: String,
        function: String,
        vias: List<ViaItem>,
        width: (ViaItem) -> Int,
        isDone: (ViaItem) -> Boolean,
    ) {
        val treated = vias.filter(isDone)
        if (treated.isEmpty()) return
        val writer = writer()
        val item = ItemAttributes(ApertureFunction.other(function.substringBefore('-')))
        for (via in treated) writer.flash(FlashedShape.Circle(width(via)), via.item.at, item)
        add(ExportedFile("${desk.name}-$name.gbr", file(writer, "TF.FileFunction,Other,$function")))
    }

    private fun writer() = GerberWriter(GerberFormat(decimals = desk.options.gerberDecimals), desk.origin)

    private fun file(writer: GerberWriter, function: String) =
        writer.file(header + listOf(function, "TF.FilePolarity,Positive"), desk.stamp.remark())

    private fun drillFile(set: DrillDesk.Set): ByteArray {
        val writer = writer()
        val holes = set.tools.flatMap { it.holes }
        for (hole in holes) {
            val function = when {
                hole.isSlot && hole.kind == HoleKind.PAD -> ApertureFunction.COMPONENT_SLOT
                hole.isSlot && hole.kind == HoleKind.MECHANICAL -> ApertureFunction.MECHANICAL_SLOT
                else -> hole.kind.function
            }
            val item = ItemAttributes(function, part = (hole.item as? PadItem)?.footprint?.reference)
            if (!hole.isSlot) {
                writer.flash(FlashedShape.Circle(minOf(hole.size.x, hole.size.y)), hole.at, item)
            } else if (hole.diameter != 0) {
                writer.segment(hole.way(), hole.diameter, item)
            }
        }
        val slots = holes.count { it.isSlot }
        val tools = when (slots) {
            0 -> ",Drill"
            holes.size -> ",Rout"
            else -> ",Mixed"
        }
        return file(writer, drillFunction(set.span, set.plating, desk.copperLayers) + tools)
    }
}
