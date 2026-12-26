package dittotrace.board.tables

import dittotrace.board.Drill
import dittotrace.board.DrillFilter
import dittotrace.board.DrillSpan
import dittotrace.board.DrillSymbols
import dittotrace.board.DrillSymbols.GroupKey
import dittotrace.board.HoleMouth
import dittotrace.board.ItemKey
import dittotrace.board.Pad
import dittotrace.board.PadStack
import dittotrace.board.SideFinish
import dittotrace.board.Tolerance
import dittotrace.board.Via
import dittotrace.board.ViaFinish
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.drill
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ViaItem
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.LayerSet

/** What one run of a drill makes, the first of a hole or one that widens it from a side. */
internal class MachinedHole(
    val key: ItemKey,
    val at: Point,
    val angle: Angle,
    val kind: Kind,
    private val work: Work,
    val finish: Finish = Finish(),
) {
    /** How the drill goes: which [run] it is, how large, through which layers, and how deep where it does not go all the way. */
    class Work(val run: Run, val size: Point, val isSlot: Boolean, val span: DrillSpan, val depth: Int? = null)

    /** What holes are for, in the numbers that their groups are known by. */
    enum class Kind { UNKNOWN, THROUGH_VIA, SHORT_VIA, WIDENED_VIA, PAD, CASTELLATED, PRESS_FIT, MECHANICAL, WIDENED_PAD }

    enum class Run { FIRST, SECOND, THIRD }

    /** What is done with the hole of a via. */
    data class Finish(
        val isFilled: Boolean = false,
        val isCapped: Boolean = false,
        val isFrontCovered: Boolean = false,
        val isBackCovered: Boolean = false,
        val isFrontPlugged: Boolean = false,
        val isBackPlugged: Boolean = false,
        val hasFrontMask: Boolean = false,
        val hasBackMask: Boolean = false,
        val frontMouth: HoleMouth? = null,
        val backMouth: HoleMouth? = null,
    ) {
        val all: List<Boolean> get() = listOf(
            isFilled,
            isCapped,
            isFrontCovered,
            isBackCovered,
            isFrontPlugged,
            isBackPlugged,
            hasFrontMask,
            hasBackMask,
        )
    }

    val run: Run get() = work.run
    val size: Point get() = work.size
    val isSlot: Boolean get() = work.isSlot
    val span: DrillSpan get() = work.span
    val depth: Int? get() = work.depth
    val top: Layer get() = if (span.first.isBelow(span.last)) span.last else span.first
    val bottom: Layer get() = if (span.first.isBelow(span.last)) span.first else span.last
    val diameter: Int = if (size.x > 0 && size.y > 0) minOf(size.x, size.y) else maxOf(size.x, size.y)
    val isPlated: Boolean get() = run == Run.FIRST && kind != Kind.MECHANICAL

    fun isIn(filter: DrillFilter): Boolean {
        val isVia = kind == Kind.THROUGH_VIA || kind == Kind.SHORT_VIA
        return listOf(
            isPlated || filter.unplated,
            !isPlated || filter.plated,
            !isSlot || filter.slots,
            run == Run.FIRST || filter.backDrills,
            kind != Kind.CASTELLATED || filter.castellated,
            !isVia || filter.vias,
        ).all { it }
    }

    fun tolerance(symbols: DrillSymbols): Tolerance? = if (run == Run.FIRST) symbols.tolerance(isPlated, diameter) else null

    /** What the hole has in common with others that get the same mark, as files know it. */
    fun groupKey(symbols: DrillSymbols): String = buildString {
        append("v1")
        for (key in GroupKey.entries) if (key in symbols.groupedBy) append('|').append(part(key))
    }

    private fun part(key: GroupKey): String = when (key) {
        GroupKey.SIZE -> "d$diameter"
        GroupKey.SLOT -> if (isSlot) "s${size.x}x${size.y}" else "s-"
        GroupKey.PLATING -> if (isPlated) "p1" else "p0"
        GroupKey.SPAN -> "L${top.copperOrdinal}-${bottom.copperOrdinal}"
        GroupKey.OPERATION -> "k${run.ordinal}"
        GroupKey.HOLE_FUNCTION -> "a${kind.ordinal}"
        GroupKey.PROTECTION -> finish.all.joinToString("", "r") { if (it) "1" else "0" }
        GroupKey.POST_MACHINING -> "m${finish.frontMouth.inKey()}/${finish.backMouth.inKey()}"
    }

    private fun HoleMouth?.inKey(): String = if (this == null) "0:0:0:0" else "${if (isCone) CONE else STEP}:$size:$depth:$tenthDegrees"

    private companion object {
        const val STEP = 2
        const val CONE = 3
    }
}

/** All that is drilled into a board. */
internal fun machinedHoles(facts: BoardFacts): List<MachinedHole> {
    val holes = ArrayList<MachinedHole>()
    val maker = HoleMaker(facts, holes)
    facts.view.forEach { item ->
        when (item) {
            is ViaItem -> if (item.parent == null) maker.add(item)
            is FootprintItem -> item.pads.forEach(maker::add)
            else -> Unit
        }
    }
    return holes
}

private class HoleMaker(private val facts: BoardFacts, private val holes: MutableList<MachinedHole>) {
    private val board = facts.board
    private val enabled: LayerSet = board.layers.enabled

    fun add(via: ViaItem) {
        val item = via.item
        val size = facts.drill(via)
        if (size > 0) {
            val span = if (item.first.isBelow(item.last)) DrillSpan(item.last, item.first) else DrillSpan(item.first, item.last)
            val kind = if (span == DrillSpan()) MachinedHole.Kind.THROUGH_VIA else MachinedHole.Kind.SHORT_VIA
            val work = MachinedHole.Work(MachinedHole.Run.FIRST, Point(size, size), isSlot = false, span)
            holes += MachinedHole(via.key, item.at, Angle.ZERO, kind, work, finish(item, board.setup.vias))
        }
        addWidening(via, item.at, Angle.ZERO, item.stack, MachinedHole.Kind.WIDENED_VIA)
    }

    private fun finish(via: Via, usual: ViaFinish): MachinedHole.Finish {
        val stack = via.stack
        val ends = listOf(via.first, via.last)
        val front = stack.front.takeIf { Layer.FRONT_COPPER in ends }
        val back = stack.back.takeIf { Layer.BACK_COPPER in ends }
        fun said(side: SideFinish?, usual: Boolean, read: (SideFinish) -> Boolean?) = side != null && read(side) ?: usual
        return MachinedHole.Finish(
            stack.isFilled ?: usual.isFilled,
            stack.isCapped ?: usual.isCapped,
            said(front, usual.isFrontCovered) { it.isCovered },
            said(back, usual.isBackCovered) { it.isCovered },
            said(front, usual.isFrontPlugged) { it.isPlugged },
            said(back, usual.isBackPlugged) { it.isPlugged },
            said(front, usual.hasFrontMask) { it.hasMask },
            said(back, usual.hasBackMask) { it.hasMask },
            stack.front.mouth,
            stack.back.mouth,
        )
    }

    fun add(pad: PadItem) {
        val stack = pad.item.stack
        val drill = stack.drill?.takeIf { it.size.x != 0 }
        if (drill != null) {
            val kind = when {
                pad.item.kind == Pad.Kind.HOLE -> MachinedHole.Kind.MECHANICAL
                pad.item.role == Pad.Role.CASTELLATED -> MachinedHole.Kind.CASTELLATED
                pad.item.role == Pad.Role.PRESS_FIT -> MachinedHole.Kind.PRESS_FIT
                else -> MachinedHole.Kind.PAD
            }
            val isSlot = drill.isLong && drill.size.y > 0
            val work = MachinedHole.Work(MachinedHole.Run.FIRST, drill.size, isSlot, DrillSpan())
            val finish = MachinedHole.Finish(frontMouth = stack.front.mouth, backMouth = stack.back.mouth)
            holes += MachinedHole(pad.key, pad.placed.at, pad.placed.angle, kind, work, finish)
        }
        addWidening(pad, pad.placed.at, pad.placed.angle, stack, MachinedHole.Kind.WIDENED_PAD)
    }

    private fun addWidening(item: PlacedItem, at: Point, angle: Angle, stack: PadStack, kind: MachinedHole.Kind) {
        val runs = listOf(MachinedHole.Run.SECOND to stack.secondDrill, MachinedHole.Run.THIRD to stack.thirdDrill)
        for ((run, drill) in runs) {
            if (drill == null || !isMade(drill)) continue
            val span = DrillSpan(drill.first, drill.last, isBackDrill = true)
            val work = MachinedHole.Work(run, drill.size, drill.isLong, span, board.stackup.drillDepth(drill.first, drill.last))
            holes += MachinedHole(item.key, at, angle, kind, work)
        }
    }

    private fun isMade(drill: Drill) = drill.first in enabled && drill.last in enabled && (drill.size.x > 0 || drill.size.y > 0)

    private val Drill.isLong get() = isSlot && size.x != size.y
}
