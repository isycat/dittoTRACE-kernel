package dittotrace.board.checks

import dittotrace.board.ItemKey
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.Rule
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Severity
import dittotrace.model.Uuid

/** A fault that a check found. */
data class Violation(
    val check: BoardCheck,
    val severity: Severity,

    /** What is wrong, with the limit and the value where there are any. */
    val text: String,

    /** What is at fault, what matters most first. */
    val items: List<ItemKey>,

    /** The ids of [items]. */
    val ids: List<Uuid>,
    val at: Point,

    /** The layer it is on, or [Layer.UNDEFINED] where it is on none or on several. */
    val layer: Layer = Layer.UNDEFINED,

    /** The rule that is broken, where one is. */
    val rule: Rule? = null,

    /** The two places that are too near to each other or too far apart, where it is about that. */
    val span: Span? = null,
) {
    data class Span(val from: Point, val to: Point)
}
