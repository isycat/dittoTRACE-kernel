package dittotrace.board.checks

import dittotrace.board.ItemKey
import dittotrace.board.lengths.EqualNet
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.Exclusion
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

    /** Why it is not to be counted, where the project says that it is not. */
    val exclusion: Exclusion? = null,

    /** How unequal nets are that are to be equally long, where it is about these. */
    val unequal: Unequal? = null,
) {
    val isExcluded: Boolean get() = exclusion != null || severity == Severity.EXCLUDED

    /** What a project keeps to accept this fault. */
    fun toExclusion(comment: String = ""): Exclusion =
        Exclusion(check, at, ids.take(MOST_ITEMS), if (check in OF_LAYERS) layer.orFront() else Layer.UNDEFINED, comment)

    private fun Layer.orFront() = if (this == Layer.UNDEFINED) Layer.FRONT_COPPER else this

    private companion object {
        /** So many items of a fault are named in a project. */
        const val MOST_ITEMS = 4

        /** The checks that can find a fault at one place on several layers. */
        val OF_LAYERS = setOf(
            BoardCheck.COPPER_SLIVER,
            BoardCheck.GENERIC_WARNING,
            BoardCheck.GENERIC_ERROR,
            BoardCheck.UNCONNECTED,
            BoardCheck.STARVED_THERMAL,
        )
    }

    data class Span(val from: Point, val to: Point)

    /** The [longest] and the [shortest] of the nets of the class called [group], which may only differ by [within]. */
    data class Unequal(
        val group: String,
        val within: Int,
        val longest: EqualNet,
        val shortest: EqualNet,
        val isInTime: Boolean = false,
        /** Whether they are a pair that may not differ by more, whatever the others of the class come to. */
        val isInPair: Boolean = false,
    ) {
        val apart: Double get() = (longest.amount ?: 0.0) - (shortest.amount ?: 0.0)
    }
}
