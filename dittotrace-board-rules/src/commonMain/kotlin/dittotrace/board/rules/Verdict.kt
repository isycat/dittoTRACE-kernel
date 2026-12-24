package dittotrace.board.rules

import dittotrace.board.ZoneJoin
import dittotrace.board.view.ZoneItem
import dittotrace.model.Severity

/**
 * What the rules come to for a question. A limit that is not set is [NO_LIMIT]. Each limit is of the last rule that sets it, so they
 * may be of different rules.
 */
class Verdict internal constructor(
    val kind: ConstraintKind,
    /** The last rule that holds, whose severity counts. */
    val rule: Rule? = null,
    /** What that rule says besides limits. */
    val constraint: Constraint? = null,
    val least: Int = NO_LIMIT,
    val wanted: Int = NO_LIMIT,
    val most: Int = NO_LIMIT,
    val leastRule: Rule? = null,
    val wantedRule: Rule? = null,
    val mostRule: Rule? = null,
    /** What sets the limit where no rule does, such as a pad or the board. */
    val source: String = "",
    val zoneJoin: ZoneJoin? = constraint?.zoneJoin,
    /** The area whose ban it is. */
    val area: ZoneItem? = null,
) {
    val hasLeast: Boolean get() = least != NO_LIMIT
    val hasWanted: Boolean get() = wanted != NO_LIMIT
    val hasMost: Boolean get() = most != NO_LIMIT

    /** Whether nothing at all is said. */
    val isEmpty: Boolean get() = rule == null && source.isEmpty()

    val severity: Severity? get() = rule?.severity
    val isIgnored: Boolean get() = severity == Severity.IGNORED

    /** What reports call what sets the limits. */
    val title: String get() = title(rule)

    fun title(rule: Rule?): String = rule?.title ?: source

    /** This with the least of it from [source] and not from a rule. */
    internal fun withLeast(value: Int, source: String) =
        Verdict(kind, null, constraint, value, wanted, most, null, wantedRule, mostRule, source, zoneJoin)

    companion object {
        const val NO_LIMIT: Int = Int.MIN_VALUE
    }
}
