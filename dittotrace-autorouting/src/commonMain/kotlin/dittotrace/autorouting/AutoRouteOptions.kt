package dittotrace.autorouting

import dittotrace.board.Board
import dittotrace.board.ItemKey
import dittotrace.board.checks.Violation
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.model.LayerSet
import dittotrace.model.Severity

/** What is to be routed, and how. */
data class AutoRouteOptions(
    /** The nets to route, or null for all. */
    val nets: Set<Int>? = null,
    /** Nothing is laid out of this area, and what is missing between things out of it stays so. Null for the whole board. */
    val area: Box? = null,
    /** The copper layers that tracks can be on, or null for all but those for power. */
    val layers: LayerSet? = null,
    val aim: Aim = Aim.BALANCED,
    /** How many vias may be put in, or null for any number. */
    val mostVias: Int? = null,
    /** Whether tracks and vias of these nets that are there already may be laid anew, but for locked ones. */
    val movesOld: Boolean = false,
    /**
     * How far tracks and vias are kept from the edge of the board where rules ask for less, in nanometres, as the cut is never quite where
     * it is drawn. What finds no way like that is laid as near to the edge as the rules let it.
     */
    val edge: Int = USUAL_EDGE,
) {
    /** What is put up with to save the other. */
    enum class Aim { FEWER_VIAS, BALANCED, SHORTER_TRACKS }

    companion object {
        const val USUAL_EDGE = 300_000
    }
}

/** How far the work is. */
class AutoRouteStatus(
    val stage: Stage,
    /** How many joints were missing before, and are still missing or have no way beside the others yet. */
    val wanted: Int,
    val open: Int,
    /** How many vias were put in so far. */
    val vias: Int,
    /** How many faults the routes so far have made that are still to be repaired. */
    val faults: Int,
    /** The board with the routes as they are now, of which some may still be moved or taken out again. */
    val board: Board,
) {
    enum class Stage { ROUTING, REPAIRING, FINISHING }
}

/** Two pieces of a net that could not be joined. */
class OpenJoint(val net: Int, val from: End, val to: End, val reason: Reason) {
    /** Where one of the pieces ends, and the [item] that is there, such as a pad. */
    class End(val at: Point, val item: ItemKey)

    enum class Reason {
        /**
         * It is certain that no tracks and vias that go through the whole board can join it, wherever the other routes are: what was on the
         * board before leaves no way, or rules do. Something there has to be moved, or a rule changed.
         */
        IMPOSSIBLE,

        /** No way was found for it even with no other routes there. It is likely, but not certain, that there is none. */
        NO_WAY,

        /** It can be joined when it is alone, but no way was found beside the other routes. That there is one for all is not known. */
        NO_ROOM,

        /** An end of it is out of the area that is to be routed. */
        OUT_OF_AREA,

        /** One of the pieces is not on the board at all but beyond its edge. */
        OUT_OF_BOARD,

        /** It would take more vias than are allowed. */
        TOO_MANY_VIAS,

        /** The work was stopped before. */
        STOPPED,
    }
}

/** What came of it. */
class AutoRouteResult(
    /** The board with the new tracks and vias and with its zones filled anew. */
    val board: Board,
    /** How many joints were missing before. */
    val wanted: Int,
    val open: List<OpenJoint>,
    /** How many vias were put in, less those taken out. */
    val vias: Int,
    /**
     * What the new routes break that is to be set right by hand, such as lengths that are to be matched and pieces of zones that are cut off.
     */
    val faults: List<Violation>,
) {
    /**
     * Whether all that was missing is joined and no rule is broken for it. Anything less may be a dead end, however little is left: where
     * the other routes are now, the rest may be impossible to route or to set right. Mere warnings do not count.
     */
    val isComplete: Boolean get() = open.isEmpty() && faults.none { it.severity == Severity.ERROR }

    /** Whether it is certain that no other run with the same board and rules can be complete. */
    val isKnownImpossible: Boolean get() = open.any { it.reason in CERTAIN }

    private companion object {
        val CERTAIN = setOf(OpenJoint.Reason.IMPOSSIBLE, OpenJoint.Reason.OUT_OF_BOARD)
    }
}
