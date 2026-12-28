package dittotrace.board.format

import dittotrace.board.Constraint
import dittotrace.drawing.format.ITEM_NAME
import dittotrace.drawing.format.Words
import dittotrace.yaml.ValueKind

/** `fixed-length value 12.5`: what the geometry of some items has to fulfil. */
internal class ConstraintForm(val kind: Constraint.Kind) : Words(kind.name.lowercase().replace('_', '-')) {
    /** Millimetres or degrees. */
    val value = number("value")
    val onlyMeasures = flag("only-measured")
    val id = lastWord("id", ValueKind.ID)

    companion object {
        val ALL: Map<Constraint.Kind, ConstraintForm> = Constraint.Kind.entries.associateWith { ConstraintForm(it) }
        const val UNITS_PER_MILLIMETRE = 1e6
    }
}

/** The part of an item that a constraint is about. */
internal object MemberForm : Words() {
    val item = first("item", ITEM_NAME)
    val anchor = word("at", ValueKind.choice(Constraint.Anchor.entries))
    val corner = word("corner", ValueKind.COUNT)
}

internal const val MEMBERS = "members"
internal const val CHAIN_START = "from"
internal const val CHAIN_END = "to"
