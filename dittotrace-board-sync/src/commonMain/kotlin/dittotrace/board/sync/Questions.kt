package dittotrace.board.sync

import dittotrace.model.Uuid

/** Names a question, the same each time that the same board and schematic are compared. [of] is a net or the ids of what it is about. */
data class QuestionId(val kind: Kind, val of: String) {
    enum class Kind { COPPER_LEFT, SPLIT, SAME_NAME, OWN_NAME, JOINED, AREA }
}

/** How much copper is on a net, but for that of its parts. */
data class CopperCount(val tracks: Int, val vias: Int, val areas: Int) {
    val isEmpty: Boolean get() = tracks + vias + areas == 0
}

/** The pad called [pad] of the footprint [footprint], which is called [reference], and the net that it is on after the update. */
data class PadOfNet(val footprint: Uuid, val reference: String, val pad: String, val net: String)

/** What only a person can say about a board that follows its schematic. While it is open, what hangs on it stays as it was. */
sealed interface Question {
    val id: QuestionId

    /** The schematic no longer has [net], and there is [copper] on it. [pads] were on it, and say where the schematic has them now. */
    data class CopperLeft(val net: String, val copper: CopperCount, val pads: List<PadOfNet>) : Question {
        override val id: QuestionId get() = QuestionId(QuestionId.Kind.COPPER_LEFT, net)
    }

    /** [net] was split into the [successors], and there is something on it that goes by which of these it is. */
    data class Split(val net: String, val successors: List<String>, val copper: CopperCount) : Question {
        override val id: QuestionId get() = QuestionId(QuestionId.Kind.SPLIT, net)
    }

    /** None of the parts of [net] is left, and the schematic has a new net of that name. */
    data class SameName(val net: String, val copper: CopperCount) : Question {
        override val id: QuestionId get() = QuestionId(QuestionId.Kind.SAME_NAME, net)
    }

    /** [net] is the board's own, and the schematic has a net of that name. */
    data class OwnName(val net: String, val copper: CopperCount) : Question {
        override val id: QuestionId get() = QuestionId(QuestionId.Kind.OWN_NAME, net)
    }

    /** The tracks and vias in [piece] join a pad that has left their net to others. All [pads] that hang together are given. */
    data class Joined(override val id: QuestionId, val piece: List<Uuid>, val pads: List<PadOfNet>) : Question

    /** The [area] reaches only pads that are on others than its own net now, which are the [nets]. */
    data class AreaOnSeveral(val area: Uuid, val net: String, val nets: List<String>) : Question {
        override val id: QuestionId get() = QuestionId(QuestionId.Kind.AREA, area.toString())
    }
}

/** What a person says to a [Question]. One that does not suit it leaves it open. */
sealed interface Answer {
    /** The copper goes away: that on the net, the piece or the area. */
    data object Remove : Answer

    /** The copper stays as it is. That of a net which is left is the board's own then, under another [name] where one is given. */
    data class Keep(val name: String = "") : Answer

    /** The net or the area is the one that the schematic calls [net]. */
    data class IsNet(val net: String) : Answer

    /** The net has nothing to do with the one of the same name. What is left on it is another question. */
    data object IsAnother : Answer
}

/** What a change does beside what it says, which tells whether it can be made without asking. */
enum class ChangeEffect {
    /** It follows the schematic, takes nothing off, and the opposite change takes it back. */
    FLOWS,

    /** It puts copper on another net, or leaves copper that joins pads which are apart now. */
    MOVES_COPPER,

    /** It takes a footprint off the board or puts another in its place. */
    TAKES_OFF,
}
