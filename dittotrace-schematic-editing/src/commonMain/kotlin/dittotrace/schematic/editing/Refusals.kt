package dittotrace.schematic.editing

import dittotrace.model.Outcome

/** Carries a refusal out of the middle of an edit, no further than to [edited]. */
private class Refusal(val refused: Outcome.Refused) : Exception(refused.reason)

/** Runs an edit that [refuse] can stop, and returns why it was refused, or null. */
internal fun edited(edit: () -> Unit): Outcome.Refused? = try {
    edit()
    null
} catch (refusal: Refusal) {
    refusal.refused
}

internal fun refuse(refused: Outcome.Refused): Nothing = throw Refusal(refused)

internal fun refuse(reason: String, items: List<Int> = emptyList()): Nothing = refuse(Outcome.Refused(reason, items))
