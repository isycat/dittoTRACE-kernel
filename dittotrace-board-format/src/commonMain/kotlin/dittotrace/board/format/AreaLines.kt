package dittotrace.board.format

import dittotrace.board.RepeatOptions
import dittotrace.board.RuleArea
import dittotrace.board.ZoneJoin
import dittotrace.board.ZoneStyle
import dittotrace.drawing.format.Words
import dittotrace.geometry.Angle
import dittotrace.yaml.LineValues
import dittotrace.yaml.ValueKind
import kotlin.math.roundToLong

/** `clearance 0.2 thinnest 0.15 gap 0.3 spokes 0.3`: how an area is filled. */
internal object FillForm : Words() {
    val mode = word("as", ValueKind.choice(ZoneStyle.Mode.entries))
    val clearance = length("clearance")
    val minWidth = length("thinnest")
    val padJoin = word("joins", ValueKind.choice(ZoneJoin.entries))
    val thermalGap = length("gap")
    val spokeWidth = length("spokes")
    val corners = word("corners", ValueKind.choice(ZoneStyle.Corners.entries))
    val cornerRadius = length("corner-size")
    val islands = word("islands", ValueKind.choice(ZoneStyle.Islands.entries))

    /** In square millimetres. */
    val minIslandArea = number("smallest-island")
}

/** The lines of an area that is filled with a net of them. */
internal object HatchForm : Words() {
    val width = length("width")
    val gap = length("gap")
    val angle = word("turned", ValueKind.ANGLE)
    val smoothing = word("smoothing", ValueKind.COUNT)
    val smoothingValue = number("smoothing-size")
    val minHoleRatio = number("smallest-hole")
    val hasThinBorder = flag("thin-border")
}

/** The copper on no net that evens out the plating. */
internal object ThievingForm : Words() {
    val pattern = word("pattern", ValueKind.choice(ZoneStyle.Thieving.Pattern.entries))
    val size = length("size")
    val gap = length("gap")
    val lineWidth = length("width")
    val isStaggered = flag("staggered")
    val angle = word("turned", ValueKind.ANGLE)
}

/** How the outline is shown. */
internal object EdgeForm : Words() {
    val edge = word("edge", ValueKind.choice(ZoneStyle.Edge.entries))
    val pitch = length("pitch")
}

/** What of a layout is repeated, and which others it is linked to. */
internal object RepeatForm : Words() {
    val link = first("link", ValueKind.ID)
    val isWithoutPlacement = flag("not-places")
    val isWithoutRouting = flag("not-tracks")
    val onlyConnectedRouting = flag("only-connected-tracks")
    val isWithoutOthers = flag("not-others")
    val isWithoutLocked = flag("not-locked")
    val groupsItems = flag("grouped")
    val anchor = word("from", ValueKind.ID)
}

private const val SQUARE_MILLIMETRE = 1e12

internal class AreaLines {
    val fill = LineValues(FillForm)
    val hatch = LineValues(HatchForm)
    val thieving = LineValues(ThievingForm)
    val edge = LineValues(EdgeForm)
    val repeats = LineValues(RepeatForm)
    private val usual = ZoneStyle()

    fun set(style: ZoneStyle) {
        fill.clear()
        fill.say(FillForm.mode, style.mode, usual.mode)
        fill.say(FillForm.clearance, style.clearance, usual.clearance)
        fill.say(FillForm.minWidth, style.minWidth, usual.minWidth)
        fill.say(FillForm.padJoin, style.padJoin, usual.padJoin)
        fill.say(FillForm.thermalGap, style.thermalGap, usual.thermalGap)
        fill.say(FillForm.spokeWidth, style.spokeWidth, usual.spokeWidth)
        fill.say(FillForm.corners, style.corners, usual.corners)
        fill.say(FillForm.cornerRadius, style.cornerRadius, usual.cornerRadius)
        fill.say(FillForm.islands, style.islands, usual.islands)
        if (style.minIslandArea != usual.minIslandArea) fill[FillForm.minIslandArea] = style.minIslandArea / SQUARE_MILLIMETRE
        set(style.hatch)
        set(style.thieving)
        edge.clear()
        edge.say(EdgeForm.edge, style.edge, usual.edge)
        edge.say(EdgeForm.pitch, style.edgePitch, usual.edgePitch)
    }

    private fun set(lines: ZoneStyle.Hatch) {
        val usual = usual.hatch
        hatch.clear()
        hatch.say(HatchForm.width, lines.width, usual.width)
        hatch.say(HatchForm.gap, lines.gap, usual.gap)
        hatch.say(HatchForm.angle, lines.angle, usual.angle)
        hatch.say(HatchForm.smoothing, lines.smoothing, usual.smoothing)
        hatch.say(HatchForm.smoothingValue, lines.smoothingValue, usual.smoothingValue)
        hatch.say(HatchForm.minHoleRatio, lines.minHoleRatio, usual.minHoleRatio)
        hatch.say(HatchForm.hasThinBorder, !lines.hasWideBorder)
    }

    private fun set(dots: ZoneStyle.Thieving) {
        val usual = usual.thieving
        thieving.clear()
        thieving.say(ThievingForm.pattern, dots.pattern, usual.pattern)
        thieving.say(ThievingForm.size, dots.size, usual.size)
        thieving.say(ThievingForm.gap, dots.gap, usual.gap)
        thieving.say(ThievingForm.lineWidth, dots.lineWidth, usual.lineWidth)
        thieving.say(ThievingForm.isStaggered, dots.isStaggered)
        thieving.say(ThievingForm.angle, dots.angle, usual.angle)
    }

    fun set(repetition: RuleArea.Repetition) {
        val options = repetition.options
        repeats.clear()
        repeats[RepeatForm.link] = repetition.link
        repeats.say(RepeatForm.isWithoutPlacement, !options.placement)
        repeats.say(RepeatForm.isWithoutRouting, !options.routing)
        repeats.say(RepeatForm.onlyConnectedRouting, options.onlyConnectedRouting)
        repeats.say(RepeatForm.isWithoutOthers, !options.otherItems)
        repeats.say(RepeatForm.isWithoutLocked, !options.lockedItems)
        repeats.say(RepeatForm.groupsItems, options.groupsItems)
        repeats[RepeatForm.anchor] = options.anchor
    }

    fun clear() = listOf(fill, hatch, thieving, edge, repeats).forEach { it.clear() }

    /** How the area is filled that the lines were read of. */
    fun style(): ZoneStyle = ZoneStyle(
        fill[FillForm.clearance] ?: usual.clearance,
        fill[FillForm.minWidth] ?: usual.minWidth,
        fill[FillForm.padJoin] ?: usual.padJoin,
        fill[FillForm.thermalGap] ?: usual.thermalGap,
        fill[FillForm.spokeWidth] ?: usual.spokeWidth,
        fill[FillForm.corners] ?: usual.corners,
        fill[FillForm.cornerRadius] ?: usual.cornerRadius,
        fill[FillForm.islands] ?: usual.islands,
        fill[FillForm.minIslandArea]?.let { (it * SQUARE_MILLIMETRE).roundToLong() } ?: usual.minIslandArea,
        fill[FillForm.mode] ?: usual.mode,
        hatched(),
        dotted(),
        edge[EdgeForm.edge] ?: usual.edge,
        edge[EdgeForm.pitch] ?: usual.edgePitch,
    )

    private fun hatched(): ZoneStyle.Hatch {
        val usual = usual.hatch
        return ZoneStyle.Hatch(
            hatch[HatchForm.width] ?: usual.width,
            hatch[HatchForm.gap] ?: usual.gap,
            hatch[HatchForm.angle] ?: Angle.ZERO,
            hatch[HatchForm.smoothing] ?: usual.smoothing,
            hatch[HatchForm.smoothingValue] ?: usual.smoothingValue,
            hatch[HatchForm.minHoleRatio] ?: usual.minHoleRatio,
            HatchForm.hasThinBorder !in hatch,
        )
    }

    private fun dotted(): ZoneStyle.Thieving {
        val usual = usual.thieving
        return ZoneStyle.Thieving(
            thieving[ThievingForm.pattern] ?: usual.pattern,
            thieving[ThievingForm.size] ?: usual.size,
            thieving[ThievingForm.gap] ?: usual.gap,
            thieving[ThievingForm.lineWidth] ?: usual.lineWidth,
            ThievingForm.isStaggered in thieving,
            thieving[ThievingForm.angle] ?: Angle.ZERO,
        )
    }

    fun repetition(): RuleArea.Repetition {
        val options = RepeatOptions(
            RepeatForm.isWithoutPlacement !in repeats,
            RepeatForm.isWithoutRouting !in repeats,
            RepeatForm.onlyConnectedRouting in repeats,
            RepeatForm.isWithoutOthers !in repeats,
            RepeatForm.groupsItems in repeats,
            RepeatForm.isWithoutLocked !in repeats,
            repeats[RepeatForm.anchor],
        )
        return RuleArea.Repetition(checkNotNull(repeats[RepeatForm.link]), options)
    }
}
