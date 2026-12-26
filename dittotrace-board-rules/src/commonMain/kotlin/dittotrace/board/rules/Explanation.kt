package dittotrace.board.rules

import dittotrace.board.view.PlacedItem
import dittotrace.model.Layer

/** What was looked at for a verdict: a rule, and what it asks for. */
class Reason(val rule: Rule, val limits: Limits, val part: Part) {
    enum class Part {
        /** What it asks for is what counts. */
        COUNTS,

        /** It holds, but others that hold count before it. */
        OVERRULED,

        /** It is not about these things. */
        DOES_NOT_HOLD,
    }
}

/**
 * Why a verdict is what it is, as an answer to "why this gap?". Where [reasons] has none that counts, something in the items or in the
 * board itself sets the limits, and the verdict names it as its source.
 */
class Explanation(
    val verdict: Verdict,
    /** The rules for this kind of thing, from the strongest on. */
    val reasons: List<Reason>,
)

/** The verdict for [a], or for [a] and [b] together, on [layer], with the rules that were looked at for it. */
fun Judge.explain(kind: ConstraintKind, a: PlacedItem, b: PlacedItem? = null, layer: Layer = Layer.UNDEFINED): Explanation {
    val verdict = verdict(kind, a, b, layer)
    val deciding = listOfNotNull(verdict.rule, verdict.leastRule, verdict.wantedRule, verdict.mostRule).takeIf { verdict.source.isEmpty() }
    val reasons = considered(kind, a, b, layer).map { (clause, holds) ->
        val part = when {
            deciding.orEmpty().any { it === clause.rule } -> Reason.Part.COUNTS
            holds -> Reason.Part.OVERRULED
            else -> Reason.Part.DOES_NOT_HOLD
        }
        Reason(clause.rule, clause.constraint.limits, part)
    }
    return Explanation(verdict, reasons)
}
