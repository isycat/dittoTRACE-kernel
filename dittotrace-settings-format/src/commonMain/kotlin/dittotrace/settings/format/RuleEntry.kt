package dittotrace.settings.format

import dittotrace.board.rules.ConstraintKind

/** One design rule as texts. Without a [name] it is only a [note] after the last rule. */
internal data class RuleEntry(
    val name: String?,
    val condition: String?,
    val layer: String?,
    val severity: String?,
    val limits: Map<ConstraintKind, RuleLimit>,
    val note: String,
)

/** What a rule limits something to. */
internal sealed interface RuleLimit {
    /** The least, the wanted and the most, each as rule files have it; empty where there is none. */
    data class Range(val least: String, val wanted: String, val most: String, val isWithinPairs: Boolean) : RuleLimit

    /** Words, for what is forbidden and how areas join pads, or a condition that must hold. */
    data class Words(val words: List<String>) : RuleLimit

    data class ReturnPath(val layer: String, val net: String) : RuleLimit
}

/** That a rule file says something that has no words here, or says it in a way that KiCad does not take either. */
internal class UnfitRules : Exception()

internal fun unfit(): Nothing = throw UnfitRules()
