package dittotrace.board.checks

import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.view.PlacedItem
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.LayerSet

/** Looks for faults of some kinds. It holds nothing, so that it can serve all threads. */
internal sealed class Check {
    /** What it reports. */
    abstract val finds: List<BoardCheck>

    /** The kinds of rules it goes by. */
    open val kinds: List<ConstraintKind> get() = emptyList()

    /** Whether it can find anything under the rules of [scope]. */
    open fun isNeeded(scope: CheckScope): Boolean = true

    /** Whether something that all it finds depends on is not as it was in [older]. */
    open fun isOutdated(scope: CheckScope, older: CheckScope): Boolean = false
}

/**
 * Looks at one item after the other, or at pairs of them. What it finds for an item, or for a pair, must depend on these alone and
 * on what else it says here. It has to find the same pairs whichever of the two it starts from, and must leave a pair to
 * the other where [Desk.isMine] says so.
 */
internal abstract class ItemCheck : Check() {
    /** Whether it asks what is joined to an item, and what is joined to that. */
    open val readsJoints: Boolean get() = false

    open fun reach(scope: CheckScope): Int = 0

    abstract fun check(item: PlacedItem, desk: Desk)
}

/** An item check whose verdict on an item depends on others that are within [reach] of it, and not only on pairs with them. */
internal abstract class WatchfulCheck : ItemCheck() {
    /** Whether it looks around [item]. */
    abstract fun watches(item: PlacedItem): Boolean

    /** The layers on which a change of [item] matters to those near it. */
    abstract fun layersTouched(item: PlacedItem, scope: CheckScope): LayerSet
}

/** Looks at one net after the other. What it finds may only depend on what is joined in the net. */
internal abstract class NetCheck : Check() {
    abstract fun check(net: Int, desk: Desk)
}

/** The copper of [net], or of all nets where that is [Desk.NO_NET], on [layer]. */
internal data class Spread(val net: Int, val layer: Layer)

/** Looks at the copper of a layer together. What it finds may only depend on the items there, and what is joined to them. */
internal abstract class LayerCheck : Check() {
    /** Whether each net is looked at by itself. Else what has no net counts as well. */
    abstract val isByNet: Boolean

    abstract fun check(spread: Spread, items: List<PlacedItem>, desk: Desk)
}

/** Looks at the board as a whole. */
internal abstract class BoardWideCheck : Check() {
    /** Whether a change of [item] can change what is found. */
    abstract fun isTouchedBy(item: PlacedItem): Boolean

    abstract fun check(desk: Desk)
}

/** Where two things are to each other. */
internal class Place(val at: Point, val span: Violation.Span? = null)
