package dittotrace.footprint.checks

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.checks.BoardReport
import dittotrace.board.checks.Violation
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.LeastSizes
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.RuleSettings
import dittotrace.board.view.BoardTexts
import dittotrace.board.view.BoardView
import dittotrace.expressions.Surroundings
import dittotrace.footprints.FootprintStyle
import dittotrace.footprints.bodyBox
import dittotrace.footprints.withCourtyard
import dittotrace.footprints.withSilkOffPads
import dittotrace.geometry.Transform
import dittotrace.model.Layer
import dittotrace.model.Severity
import dittotrace.model.Table
import dittotrace.nets.NetClass
import dittotrace.nets.NetClasses

/** What a footprint is held against. */
data class InspectionWish(
    /** The numbers of the pins of the symbol, where it is known which one it is for. */
    val pins: Set<String>? = null,
    /** The limits of the board, or of the maker of boards. Two pads with different numbers are taken to be of different nets. */
    val limits: LeastSizes = LeastSizes(clearance = 100_000, hole = 200_000, holeClearance = 200_000),
    val style: FootprintStyle = FootprintStyle.USUAL,
)

/** The faults of this footprint on its own, the worst first. */
fun Footprint.inspected(wish: InspectionWish = InspectionWish()): List<FootprintFault> {
    val own = copy(transform = Transform())
    return (own.ruleFaults(wish) + PadInspection(own, wish).faults() + PartInspection(own, wish.style).faults())
        .sortedByDescending { it.severity }
}

/** What the checks of a board say about one with nothing else on it. */
private fun Footprint.ruleFaults(wish: InspectionWish): List<FootprintFault> {
    val nets = Nets().edited { pads.forEach { if (it.canHaveNumber && it.number.isNotEmpty()) named(it.number) } }
    val placed = copy(pads = pads.map { pad -> pad.copy(net = nets.find(pad.number).takeIf { pad.canHaveNumber } ?: Nets.NONE) })
    val board = Board(Table.of(listOf(placed)), nets)
    val severities = BoardCheck.entries.associateWith { SEVERITIES[it] ?: Severity.IGNORED }
    val classes = NetClasses(NetClass.DEFAULT.copy(clearance = wish.limits.clearance))
    val book = RuleBook(BoardFacts(BoardView(BoardTexts(board, StillWorld)), classes), RuleSettings(wish.limits, severities))
    return BoardReport.of(book).violations.map { it.toFault(this, wish.style) }
}

private fun Violation.toFault(footprint: Footprint, style: FootprintStyle): FootprintFault {
    val fix = when (check) {
        BoardCheck.MISSING_COURTYARD, BoardCheck.MALFORMED_COURTYARD ->
            FootprintFix("Draw the courtyard") { footprint.withCourtyard(USUAL_MARGIN, footprint.bodyBox(), style) }
        BoardCheck.SILK_OVER_MASK -> FootprintFix("Cut the silkscreen back from the pads") { footprint.withSilkOffPads(style) }
        BoardCheck.FOOTPRINT_TYPE_MISMATCH -> FootprintFix("Set what the pads show") {
            footprint.copy(mounting = footprint.otherMounting())
        }
        else -> null
    }
    return FootprintFault(FootprintFault.Kind.BOARD_RULE, severity, text, ids, at, layer, check, fix)
}

private fun Footprint.otherMounting() =
    if (mounting == Footprint.Mounting.SURFACE) Footprint.Mounting.THROUGH_HOLE else Footprint.Mounting.SURFACE

internal fun Footprint.isDrawnOn(layer: Layer): Boolean = drawings.any { it is BoardShape && it.layer == layer }

internal val Pad.isSoldered: Boolean get() =
    kind == Pad.Kind.SURFACE && role !in setOf(Pad.Role.TEST_POINT, Pad.Role.GLOBAL_FIDUCIAL, Pad.Role.LOCAL_FIDUCIAL)

/** The faults of a footprint do not depend on when it is looked at. */
private object StillWorld : Surroundings {
    override fun now(): Long = 0

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.0
}

/** As far from pads and body as with most parts. */
private const val USUAL_MARGIN = 250_000

/** The checks that say something about a footprint on its own, and how much it matters there. */
private val SEVERITIES: Map<BoardCheck, Severity> = listOf(
    BoardCheck.CLEARANCE,
    BoardCheck.SHORT,
    BoardCheck.HOLE_CLEARANCE,
    BoardCheck.HOLE_SIZE,
    BoardCheck.ANNULAR_WIDTH,
    BoardCheck.PADSTACK_INVALID,
    BoardCheck.PAD_WITHOUT_HOLE,
    BoardCheck.MALFORMED_COURTYARD,
    BoardCheck.FOOTPRINT,
).associateWith { Severity.ERROR } + listOf(
    BoardCheck.HOLE_TO_HOLE,
    BoardCheck.HOLES_AT_ONE_PLACE,
    BoardCheck.PADSTACK,
    BoardCheck.MISSING_COURTYARD,
    BoardCheck.FOOTPRINT_TYPE_MISMATCH,
    BoardCheck.SILK_OVER_MASK,
    BoardCheck.LINE_WIDTH,
    BoardCheck.TEXT_HEIGHT,
    BoardCheck.MIRRORED_TEXT_ON_FRONT_LAYER,
    BoardCheck.UNMIRRORED_TEXT_ON_BACK_LAYER,
).associateWith { Severity.WARNING }
