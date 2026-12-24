package dittotrace.board.checks

import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.Exclusion
import dittotrace.geometry.Point

/** These faults with those marked that [exclusions] are about. */
internal fun List<Violation>.accepting(exclusions: List<Exclusion>): List<Violation> {
    if (exclusions.isEmpty()) return this
    val byPlace: Map<Pair<BoardCheck, Point>, List<Exclusion>> = exclusions.groupBy { it.check to it.at }
    return map { violation ->
        val near = byPlace[violation.check to violation.at] ?: return@map violation
        val wanted = violation.toExclusion()
        near.find { it.isSameFault(wanted) }?.let { violation.copy(exclusion = it) } ?: violation
    }
}
