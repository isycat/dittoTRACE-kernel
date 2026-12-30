package dittotrace.board.sync

import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.model.UuidPath

/** Names a question, the same each time that the same board and schematic are compared. [of] is a net or the ids of what it is about. */
data class QuestionId(val kind: Kind, val of: String) {
    enum class Kind { COPPER_LEFT, SPLIT, SAME_NAME, OWN_NAME, JOINED, AREA, BOTH, FOOTPRINT, PART_GONE, TAKEN_OFF, MERGED }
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

    /**
     * The changes that are not to be made while this is left open, as nothing would tell of it any more after them. Those that wait for
     * the answer anyway are not among them.
     */
    val holds: Set<ChangeId> get() = emptySet()

    /**
     * The schematic no longer has [net], and there is [copper] on it. [pads] were on it, and say where the schematic has them now. If it
     * [isNameUsed], another net of the schematic is called that and has to wait.
     */
    data class CopperLeft(val net: String, val copper: CopperCount, val pads: List<PadOfNet>, val isNameUsed: Boolean = false) : Question {
        override val id: QuestionId get() = QuestionId(QuestionId.Kind.COPPER_LEFT, net)
    }

    /**
     * [net] was split into the [successors], and what is [loose] on it goes by which of these it is. The first has most of
     * its pins. All on it is [copper].
     */
    data class Split(val net: String, val successors: List<String>, val copper: CopperCount, val loose: List<Uuid>) : Question {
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

    /**
     * [net] and [into] are one net in the schematic now, and there is [copper] on [net], which goes to the other by [change] where that is
     * chosen.
     */
    data class Merged(val change: ChangeId, val net: String, val into: String, val copper: CopperCount) : Question {
        override val holds: Set<ChangeId> get() = setOf(change)
        override val id: QuestionId get() = QuestionId(QuestionId.Kind.MERGED, net)
    }

    /**
     * The tracks and vias in [piece] join the [pin], which has left their net [net], to others. All [pads] that hang together are given.
     * There is one for each pin, however many leave their nets at once.
     */
    data class Joined(override val id: QuestionId, val pin: PadOfNet, val net: String, val piece: List<Uuid>, val pads: List<PadOfNet>) :
        Question {
        override val holds: Set<ChangeId> get() = setOf(changeOf(pin.footprint, pin.pad))
    }

    /** The [area] reaches only pads that are on others than its own net now, which are the [nets]. The [pads] are those that it reaches. */
    data class AreaOnSeveral(val area: Uuid, val net: String, val nets: List<String>, val pads: List<PadOfNet>) : Question {
        override val holds: Set<ChangeId> get() = pads.mapTo(LinkedHashSet()) { changeOf(it.footprint, it.pad) }
        override val id: QuestionId get() = QuestionId(QuestionId.Kind.AREA, area.toString())
    }

    /**
     * Something of the part [reference] is [board] on the board and [schematic] in the schematic, and was [before] when the two last
     * matched. [change] is what an update would do about it.
     */
    data class BothChanged(
        override val id: QuestionId,
        val change: ChangeId,
        val reference: String,
        val before: String,
        val schematic: String,
        val board: String,
    ) : Question

    /**
     * The schematic asks for another footprint for the part [reference], [now] in the place of [was], and that doesn't suit the tracks and
     * vias around it: so many would be [missing] the pad of their net, and so many [touching] one of another. It is made by [change] where
     * that is chosen, and never moves or removes any of them.
     */
    data class OtherFootprint(
        val change: ChangeId,
        val reference: String,
        val was: String,
        val now: String,
        val missing: Int,
        val touching: Int,
    ) : Question {
        override val holds: Set<ChangeId> get() = setOf(change)
        override val id: QuestionId get() = QuestionId(QuestionId.Kind.FOOTPRINT, change.of)
    }

    /** The part of [footprint] is not in the schematic. It can be one of the parts [like] it that have no footprint. */
    data class PartGone(
        val footprint: Uuid,
        val reference: String,
        val value: String,
        val source: LibraryId,
        val isLocked: Boolean,
        val like: List<LikePart>,
    ) : Question {
        override val id: QuestionId get() = QuestionId(QuestionId.Kind.PART_GONE, footprint.toString())
    }

    /** The part [reference] was taken off the board by hand, and the schematic has it still. */
    data class TakenOff(val part: UuidPath, val reference: String) : Question {
        override val id: QuestionId get() = QuestionId(QuestionId.Kind.TAKEN_OFF, part.toString())
    }
}

/** The change that puts the pads called [number] of [footprint] on another net. */
fun changeOf(footprint: Uuid, number: String): ChangeId = ChangeId(ChangeId.Kind.NET, footprint.toString(), number)

/**
 * The design says something of the net [net] by its name, and that is called [now] while another net has its old name. What is said can
 * go with the net or stay with the name. This is about a design and not one board, so it is no [Question] of an update.
 */
data class EntryOfNet(val net: String, val now: String, val classes: List<String>, val hasColor: Boolean, val chain: String?)

/** A part whose symbol is at [path] and which has no footprint, and in what it is like one that lost its part. */
data class LikePart(
    val path: UuidPath,
    val reference: String,
    val sameReference: Boolean,
    val sameValue: Boolean,
    val sameFootprint: Boolean,
)

/** What a person says to a [Question]. One that does not suit it leaves it open. */
sealed interface Answer {
    /** The copper goes away: that on the net, the piece or the area. Or the footprint does. */
    data object Remove : Answer

    /** The copper stays as it is. That of a net which is left is the board's own then, under another [name] where one is given. A
     * footprint is not in the schematic from now on. */
    data class Keep(val name: String = "") : Answer

    /** The net or the area is the one that the schematic calls [net]. */
    data class IsNet(val net: String) : Answer

    /**
     * The net has nothing to do with the one of the same name, and gets a free name so that the other can have its own. The footprint is
     * not that of any part like it, which then gets one of its own. What is left is another question in both cases.
     */
    data object IsAnother : Answer

    /** It is to be as the schematic has it. */
    data object Schematic : Answer

    /** It is to be as the board has it, which the schematic can take then. */
    data object Board : Answer

    /** The footprint is that of the part whose symbol is at [path]. */
    data class IsPart(val path: UuidPath) : Answer

    /** The part comes onto the board again. */
    data object PutBack : Answer

    /** The board is without the part on purpose. */
    data object LeaveOut : Answer
}

/** What a change does beside what it says, which tells whether it can be made without asking. */
enum class ChangeEffect {
    /** It follows the schematic, takes nothing off, and the opposite change takes it back. */
    FLOWS,

    /** The board has never matched the schematic, so that nobody knows which of the two is right. */
    NO_AUTHOR,

    /** It puts copper on another net, or leaves copper that joins pads which are apart now. */
    MOVES_COPPER,

    /** It takes a footprint off the board or puts another in its place. */
    TAKES_OFF,
}
