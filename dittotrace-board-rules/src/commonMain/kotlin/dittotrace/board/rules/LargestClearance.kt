package dittotrace.board.rules

import dittotrace.board.Pad
import dittotrace.board.Zone

/** The most that the rules or the items on the board ask for. */
fun RuleBook.largestClearance(): Int {
    var most = settings.least.let { maxOf(maxOf(it.clearance, it.holeClearance), it.holeToHole, it.edgeClearance) }
    for (kind in KINDS) most = maxOf(most, strictest(kind)?.second?.limits?.least ?: 0)
    facts.view.forEach { item ->
        when (val on = item.item) {
            is Pad -> most = maxOf(most, on.clearance ?: 0, item.footprint?.overrides?.clearance ?: 0)
            is Zone -> most = maxOf(most, on.style.clearance)
            else -> Unit
        }
    }
    return minOf(most, WIDEST)
}

private const val WIDEST = 500_000_000

private val KINDS = listOf(
    ConstraintKind.CLEARANCE,
    ConstraintKind.HOLE_CLEARANCE,
    ConstraintKind.HOLE_TO_HOLE,
    ConstraintKind.EDGE_CLEARANCE,
    ConstraintKind.PHYSICAL_CLEARANCE,
    ConstraintKind.PHYSICAL_HOLE_CLEARANCE,
)
