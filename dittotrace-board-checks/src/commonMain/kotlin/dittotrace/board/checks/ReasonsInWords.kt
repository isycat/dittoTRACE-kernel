package dittotrace.board.checks

import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Explanation
import dittotrace.board.rules.Limits
import dittotrace.board.rules.Reason
import dittotrace.board.rules.Verdict

private const val THOUSAND = 1000.0

/** The explanation as sentences: first what counts and what sets it, then what was overruled by that. Rules about other things are left out. */
fun Explanation.inWords(): List<String> {
    val kind = verdict.kind
    val counts = verdict.limits().inWords(kind)
    val first = when {
        verdict.isEmpty -> "Nothing sets a ${kind.inWords()} here."
        counts.isEmpty() -> "The ${kind.inWords()} is set by ${verdict.title}."
        else -> "The ${kind.inWords()} is $counts, set by ${setters().joinToString(" and ")}."
    }
    val overruled = reasons.filter { it.part == Reason.Part.OVERRULED && !it.limits.isEmpty }
        .map { "${it.rule.title.replaceFirstChar(Char::uppercase)} asks for ${it.limits.inWords(kind)}, but does not count here." }
    return listOf(first) + overruled.distinct()
}

private fun Verdict.limits() = Limits(least.takeIf { hasLeast }, wanted.takeIf { hasWanted }, most.takeIf { hasMost })

private fun Explanation.setters(): List<String> = with(verdict) {
    val rules = listOfNotNull(leastRule.takeIf { hasLeast }, wantedRule.takeIf { hasWanted }, mostRule.takeIf { hasMost })
    if (source.isNotEmpty() || rules.isEmpty()) listOf(title) else rules.map { it.title }.distinct()
}

/** What rule files call it, as words. */
private fun ConstraintKind.inWords(): String = word.replace('_', ' ')

private fun Limits.inWords(kind: ConstraintKind): String {
    fun shown(value: Int) = when (kind.measure) {
        ConstraintKind.Measure.DEGREES -> "$value°"
        ConstraintKind.Measure.RATIO -> "${value / THOUSAND}"
        ConstraintKind.Measure.COUNT, ConstraintKind.Measure.NONE -> "$value"
        else -> measure(value)
    }
    val (least, wanted, most) = this
    if (least != null && least == most) return "exactly ${shown(least)}"
    return listOfNotNull(
        least?.let { "at least ${shown(it)}" },
        wanted?.takeIf { it != least }?.let { "best ${shown(it)}" },
        most?.let { "at most ${shown(it)}" },
    ).joinToString(", ")
}
