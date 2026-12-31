package dittotrace.board.fabrication.step

import dittotrace.board.Drill
import dittotrace.board.HoleMouth
import dittotrace.board.Pad
import dittotrace.board.PadStack
import dittotrace.board.view.BoardView
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.ViaItem
import dittotrace.geometry.ThickSegment
import dittotrace.model.Layer
import dittotrace.step.Ring
import kotlin.math.PI
import kotlin.math.tan

/** A hole along [way] in the board, made by several [cuts], the first of which is the drill itself. */
internal class DrilledHole(val way: ThickSegment, val cuts: List<Cut>, val isVia: Boolean, val isPlated: Boolean, val reference: String) {
    val isSlot: Boolean get() = !way.segment.isPoint

    private val drill: Cut get() = cuts.first()

    /** Whether anything goes deeper or wider than the drill. */
    val isWidened: Boolean get() = cuts.size > 1

    /** The walls of the hole in a body from [top] to [bottom], widened by nothing where it is a slot. */
    fun walls(top: Double, bottom: Double): List<List<Ring>> = profiles(if (isSlot) cuts.take(1) else cuts, top, bottom)

    /** The radius of the hole at the height [z], or 0 where it does not come. */
    fun radius(z: Double): Double = cuts.filter { z < it.top && z > it.bottom }.maxOfOrNull { it.radius(z) } ?: 0.0

    /** From where to where the plated wall of the drill is left. */
    fun barrels(): List<ClosedFloatingPointRange<Double>> {
        if (!isPlated) return emptyList()
        val others = cuts.drop(1)
        val left = ArrayList<ClosedFloatingPointRange<Double>>()
        for ((upper, lower) in heights(cuts, drill.top, drill.bottom).zipWithNext()) {
            val middle = (upper + lower) / 2
            if (others.any { middle < it.top && middle > it.bottom && it.radius(middle) >= drill.topRadius }) continue
            val last = left.lastOrNull()
            if (last?.start == upper) left[left.lastIndex] = lower..last.endInclusive else left += lower..upper
        }
        return left
    }
}

/** All holes of the footprints and vias in [view], on a board whose layers are at [heights]. */
internal fun holes(view: BoardView, heights: BoardHeights): List<DrilledHole> {
    val holes = ArrayList<DrilledHole>()
    view.forEach { item ->
        when (item) {
            is ViaItem -> holes += heights.hole(item)
            is FootprintItem -> item.pads.mapNotNullTo(holes) { heights.hole(it) }
            else -> Unit
        }
    }
    return holes
}

private fun BoardHeights.hole(via: ViaItem): DrilledHole {
    val cuts = cuts(via.item.stack, via.hole.width, via.item.first, via.item.last)
    return DrilledHole(via.hole, cuts, isVia = true, isPlated = true, reference = "")
}

private fun BoardHeights.hole(pad: PadItem): DrilledHole? {
    val way = pad.placed.hole ?: return null
    if (way.width <= 0) return null
    val cuts = cuts(pad.item.stack, way.width, Layer.FRONT_COPPER, Layer.BACK_COPPER)
    return DrilledHole(way, cuts, isVia = false, pad.item.kind == Pad.Kind.PLATED_HOLE, pad.footprint?.reference.orEmpty())
}

private fun BoardHeights.cuts(stack: PadStack, width: Int, first: Layer, last: Layer): List<Cut> =
    listOf(cut(width, first, last)) + listOfNotNull(cut(stack.secondDrill), cut(stack.thirdDrill)) +
        listOfNotNull(mouth(stack.front.mouth, isFront = true), mouth(stack.back.mouth, isFront = false))

private fun BoardHeights.cut(width: Int, first: Layer, last: Layer): Cut {
    val ends = listOf(copper(first), copper(last))
    return Cut(ends.maxOf { it.endInclusive }, ends.minOf { it.start }, width / 2 / Space.NANOMETRES)
}

private fun BoardHeights.cut(drill: Drill?): Cut? = drill?.takeIf { it.size.x > 0 }?.let { cut(it.size.x, it.first, it.last) }

/** What a mouth takes away, from the outside of the copper inwards. */
private fun BoardHeights.mouth(mouth: HoleMouth?, isFront: Boolean): Cut? {
    if (mouth == null || mouth.size <= 0 || (if (mouth.isCone) mouth.tenthDegrees else mouth.depth) <= 0) return null
    val radius = mouth.size / 2 / Space.NANOMETRES
    val slope = if (mouth.isCone) tan(mouth.tenthDegrees / TENTHS * PI / HALF_TURN / 2) else 0.0
    val depth = if (mouth.depth > 0) mouth.depth / Space.NANOMETRES else radius / slope
    val inner = maxOf(0.0, radius - depth * slope)
    return if (isFront) {
        Cut(outside.endInclusive, outside.endInclusive - depth, radius, inner)
    } else {
        Cut(outside.start + depth, outside.start, inner, radius)
    }
}

private const val TENTHS = 10.0
private const val HALF_TURN = 180.0
