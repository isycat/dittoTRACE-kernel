package dittotrace.autorouting

import dittotrace.board.Board
import dittotrace.board.checks.Violation
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.model.LayerSet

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
) {
    /** What is put up with to save the other. */
    enum class Aim { FEWER_VIAS, BALANCED, SHORTER_TRACKS }
}

/** How far the work is. */
class AutoRouteStatus(
    val stage: Stage,
    /** How many joints were missing before, and are still missing. */
    val wanted: Int,
    val open: Int,
    /** How many vias were put in so far. */
    val vias: Int,
    /** How many faults the routes so far have made that are still to be repaired. */
    val faults: Int,
) {
    enum class Stage { ROUTING, REPAIRING, FINISHING }
}

/** Two pieces of a net that could not be joined. */
class OpenJoint(val net: Int, val from: Point, val to: Point, val reason: Reason) {
    enum class Reason {
        /** Even with no other routes there the rules leave no way for it. */
        NO_WAY,

        /** There is a way, but others need the room. */
        NO_ROOM,

        /** An end of it is out of the area that is to be routed. */
        OUT_OF_AREA,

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
    /** What the new routes break that is to be set right by hand, such as lengths that are to be matched. */
    val faults: List<Violation>,
)
