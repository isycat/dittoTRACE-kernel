package dittotrace.board.fabrication

import dittotrace.board.Drill
import dittotrace.board.HoleMouth
import dittotrace.board.Pad
import dittotrace.board.PadStack
import dittotrace.board.StackLayer
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.drill
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ViaItem
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.rotated
import dittotrace.model.Layer

/** What a hole is for, in the order in which files list the holes of one size. */
internal enum class HoleKind { VIA, SHORT_VIA, WIDENED_VIA, PAD, CASTELLATED, PRESS_FIT, MECHANICAL, WIDENED_PAD }

/** Between which layers a tool goes. One that [isWidening] takes the copper out of holes that are there, from [first] on. */
internal data class DrillSpan(
    val first: Layer = Layer.FRONT_COPPER,
    val last: Layer = Layer.BACK_COPPER,
    val isWidening: Boolean = false,
) : Comparable<DrillSpan> {
    val top: Layer get() = if (first.isBelow(last)) last else first
    val bottom: Layer get() = if (first.isBelow(last)) first else last
    val isThrough: Boolean get() = top == Layer.FRONT_COPPER && bottom == Layer.BACK_COPPER

    override fun compareTo(other: DrillSpan): Int = ORDER.compare(this, other)

    private companion object {
        val ORDER = compareBy<DrillSpan>({ it.top }, { it.bottom }, { !it.isWidening }, { it.first })
    }
}

/** Whether the hole is longer than wide. A round one may be given two sizes too, of which the smaller counts. */
internal val Drill.isOblong: Boolean get() = isSlot && size.x != size.y

/** A hole that a drill file asks for. */
internal class Hole(
    /** The via or pad that the hole is of. */
    val item: PlacedItem,
    val kind: HoleKind,
    val size: Point,
    val isSlot: Boolean = false,
    /** How deep a tool goes that widens the hole; null for others. */
    val depth: Int? = null,
    val frontMouth: HoleMouth? = null,
    val backMouth: HoleMouth? = null,
) {
    val at: Point = when (item) {
        is ViaItem -> item.item.at
        is PadItem -> item.placed.at
        else -> Point.ZERO
    }
    val angle: Angle = if (item is PadItem) item.placed.angle else Angle.ZERO
    val isPlated: Boolean get() = kind != HoleKind.MECHANICAL && kind != HoleKind.WIDENED_PAD && kind != HoleKind.WIDENED_VIA
    val diameter: Int = if (depth == null || (size.x > 0 && size.y > 0)) minOf(size.x, size.y) else maxOf(size.x, size.y)

    /** The way of the tool through a slot, from [start] to the end on its longer side. */
    fun way(): Segment {
        val half = if (size.x < size.y) Point(0, (size.y - size.x) / 2) else Point((size.x - size.y) / 2, 0)
        return Segment((at - half).rotated(at, angle), (at + half).rotated(at, angle))
    }
}

/** The tool for [holes] of one diameter and kind. */
internal class DrillTool(val holes: List<Hole>) {
    val diameter: Int = holes.first().diameter
    val kind: HoleKind = holes.first().kind
    val isPlated: Boolean = holes.first().isPlated
    val slots: Int = holes.count { it.isSlot }
    val depths: List<Int> = holes.mapNotNull { it.depth }

    /** Whether the holes are worked on after they are drilled. */
    val isMachined: Boolean = holes.any { it.frontMouth != null || it.backMouth != null || it.depth != null }
}

/** Which holes go into one file. */
internal enum class Plating { PLATED, BARE, BOTH }

/** The holes of a board, by the files they go into. */
internal class Holes(private val facts: BoardFacts) {
    private val board = facts.board
    private val enabled = board.layers.enabled
    private val vias = ArrayList<ViaItem>()
    private val pads = ArrayList<PadItem>()

    init {
        facts.view.forEach { item ->
            if (item is ViaItem && item.parent == null) vias += item
            if (item is FootprintItem) pads += item.pads
        }
    }

    /** Through all layers first, and then every other span of the board. */
    val spans: List<DrillSpan> = buildSet {
        for (via in vias) {
            val span = DrillSpan(via.item.first, via.item.last)
            if (!span.isThrough) add(DrillSpan(span.top, span.bottom))
            addWidening(via.item.stack)
        }
        for (pad in pads) addWidening(pad.item.stack)
    }.sorted().let { listOf(DrillSpan()) + it }

    private fun MutableSet<DrillSpan>.addWidening(stack: PadStack) {
        for (drill in listOfNotNull(stack.secondDrill, stack.thirdDrill)) if (isMade(drill)) add(drill.widening)
    }

    private val Drill.widening get() = DrillSpan(first, last, isWidening = true)

    private fun isMade(drill: Drill) = drill.first in enabled && drill.last in enabled && (drill.size.x > 0 || drill.size.y > 0)

    /** The tools for [span], from thin to thick, plated holes first. */
    fun tools(span: DrillSpan, plating: Plating): List<DrillTool> {
        val holes = ArrayList<Hole>()
        if (plating != Plating.BARE) vias.forEach { holes.addVia(it, span) }
        if (span.isWidening || span.isThrough) pads.forEach { holes.addPad(it, span, plating) }
        holes.sortWith(ORDER)
        return holes.groupBy { it.diameter to it.kind }.values.map(::DrillTool)
    }

    private fun MutableList<Hole>.addVia(via: ViaItem, span: DrillSpan) {
        val stack = via.item.stack
        if (span.isWidening) return addWidened(via, HoleKind.WIDENED_VIA, stack, span)
        val own = DrillSpan(via.item.first, via.item.last)
        if (own.top != span.top || own.bottom != span.bottom) return
        val size = facts.drill(via)
        if (size == 0) return
        val kind = if (span.isThrough) HoleKind.VIA else HoleKind.SHORT_VIA
        add(Hole(via, kind, Point(size, size), frontMouth = stack.front.mouth, backMouth = stack.back.mouth))
    }

    private fun MutableList<Hole>.addPad(pad: PadItem, span: DrillSpan, plating: Plating) {
        val stack = pad.item.stack
        if (span.isWidening) return addWidened(pad, HoleKind.WIDENED_PAD, stack, span)
        val isBare = pad.item.kind == Pad.Kind.HOLE
        if (plating != Plating.BOTH && isBare != (plating == Plating.BARE)) return
        val drill = stack.drill?.takeIf { it.size.x != 0 } ?: return
        val kind = when {
            isBare -> HoleKind.MECHANICAL
            pad.item.role == Pad.Role.CASTELLATED -> HoleKind.CASTELLATED
            pad.item.role == Pad.Role.PRESS_FIT -> HoleKind.PRESS_FIT
            else -> HoleKind.PAD
        }
        val isSlot = drill.isOblong && drill.size.y > 0
        add(Hole(pad, kind, drill.size, isSlot, frontMouth = stack.front.mouth, backMouth = stack.back.mouth))
    }

    private fun MutableList<Hole>.addWidened(item: PlacedItem, kind: HoleKind, stack: PadStack, span: DrillSpan) {
        for (drill in listOfNotNull(stack.secondDrill, stack.thirdDrill)) {
            if (!isMade(drill) || drill.widening != span) continue
            add(Hole(item, kind, drill.size, drill.isOblong, depth(drill)))
        }
    }

    /** How deep the tool of [drill] goes: from the outside through its last layer and halfway into what is after that. */
    private fun depth(drill: Drill): Int {
        val solid = board.stackup.layers.filter { it.kind == StackLayer.Kind.COPPER || it.kind == StackLayer.Kind.DIELECTRIC }
        val way = if (drill.last.isBelow(drill.first)) solid else solid.reversed()
        val end = way.indexOfFirst { it.layer == drill.last }
        if (end < 0) return way.sumOf { it.thickness }
        return way.take(end + 1).sumOf { it.thickness } + (way.getOrNull(end + 1)?.sheets?.sumOf { it.thickness / 2 } ?: 0)
    }

    private companion object {
        val ORDER = compareBy<Hole>({ !it.isPlated }, { it.diameter }, { it.kind }, { it.at.x }, { it.at.y })
    }
}

/** The number of [layer] in files, counted from the front on from 1. */
internal fun layerNumber(layer: Layer, copperLayers: Int): Int = if (layer == Layer.BACK_COPPER) copperLayers else layer.copperOrdinal + 1

/** What a drill file with [plating] for [span] says it is for. */
internal fun drillFunction(span: DrillSpan, plating: Plating, copperLayers: Int): String {
    val first = layerNumber(span.top, copperLayers)
    val last = layerNumber(span.bottom, copperLayers)
    val kind = when {
        span.isWidening -> ",Blind"
        plating == Plating.BARE -> ",NPTH"
        plating == Plating.BOTH -> ""
        first == 1 && last == copperLayers -> ",PTH"
        first == 1 || last == copperLayers -> ",Blind"
        else -> ",Buried"
    }
    val walls = when {
        span.isWidening || plating == Plating.BARE -> "NonPlated"
        plating == Plating.BOTH -> "MixedPlating"
        else -> "Plated"
    }
    return "TF.FileFunction,$walls,$first,$last$kind"
}
