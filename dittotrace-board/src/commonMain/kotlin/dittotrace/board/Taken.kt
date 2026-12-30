package dittotrace.board

import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.model.UuidPath

/** Marks what sets how a board was when it last matched its schematic. Only what matches the two may, and what reads a board. */
@RequiresOptIn(message = "Edits of a board leave how it last matched its schematic as it is.")
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CONSTRUCTOR)
annotation class ChangesWhatWasTaken

/**
 * What the schematic of a part says as well, as it was when its board last matched that. Nets go by their names, since those of then may
 * be gone.
 */
data class TakenPart(
    val reference: String,
    val source: LibraryId,

    /** The value and the fields that symbols have too. One with nothing in it is not among them. */
    val fields: Map<String, String>,

    /** Those of [LINKED]. */
    val attributes: Set<Footprint.Attribute>,

    /** The nets of the pads by their numbers: each once, in the order of the ids of the pads, and "" for none. */
    val pads: Map<String, List<String>>,
) {
    companion object {
        /** What a footprint and its symbol both say of a part. */
        val LINKED: Set<Footprint.Attribute> = setOf(
            Footprint.Attribute.NOT_FITTED,
            Footprint.Attribute.NOT_IN_BOM,
            Footprint.Attribute.NOT_IN_SIMULATION,
            Footprint.Attribute.NOT_IN_POSITION_FILES,
        )

        /** The fields that are no matter of the board, or are told in another way. */
        private val OTHERS = setOf(FootprintField.REFERENCE, "Footprint", "Component Class")

        /** What [footprint] says now, on a board with these [nets]. */
        fun of(footprint: Footprint, nets: Nets): TakenPart {
            val pads = LinkedHashMap<String, LinkedHashSet<String>>()
            for (pad in footprint.pads.sortedBy { it.id }) {
                if (pad.number.isNotEmpty() && pad.layers.copper.isNotEmpty()) {
                    pads.getOrPut(pad.number) { LinkedHashSet() } += nets.name(pad.net)
                }
            }
            return TakenPart(
                footprint.reference,
                footprint.source,
                footprint.fields.filter { it.name !in OTHERS && it.value.isNotEmpty() }.associate { it.name to it.value },
                footprint.attributes intersect LINKED,
                pads.mapValues { it.value.toList() },
            )
        }
    }
}

/**
 * How a board was when it last matched its schematic. Edits of the board leave it alone, so what is otherwise now was changed on the
 * board. A footprint that this does not know counts as matching the way it is.
 */
class Taken @ChangesWhatWasTaken constructor(
    /** The parts as they were then, by the ids of their footprints. */
    private val footprints: Map<Uuid, Footprint>,

    /** The nets that those are on. */
    private val nets: Nets,

    /** What the schematic said of parts where the board had it otherwise already. */
    private val changed: Map<Uuid, TakenPart> = emptyMap(),

    /** The references of parts that were off the board already though the schematic has them, by the paths to their symbols. */
    private val removed: Map<UuidPath, String> = emptyMap(),

    /** Whether the board ever matched. Nobody can say who changed what on one that did not. */
    val isKnown: Boolean = true,
) {
    /** What the schematic said of [footprint], a part of [board], or null where that is what it says now. */
    fun of(footprint: Footprint, board: Board): TakenPart? {
        val then = changed[footprint.id] ?: footprints[footprint.id]?.let {
            if (it === footprint && nets === board.nets) return null
            TakenPart.of(it, nets)
        }
        return then?.takeIf { it != TakenPart.of(footprint, board.nets) }
    }

    /** The references of the parts that were taken off [board] by hand, by the paths to their symbols. */
    fun removedFrom(board: Board): Map<UuidPath, String> {
        val there = HashSet<UuidPath>()
        board.items.forEach { _, item -> if (item is Footprint) there += item.origin.path }
        val gone = LinkedHashMap(removed)
        for (it in footprints.values) {
            if (it.origin.path.steps.isNotEmpty() && Footprint.Attribute.BOARD_ONLY !in it) {
                gone[it.origin.path] = changed[it.id]?.reference ?: it.reference
            }
        }
        return gone.filterKeys { it !in there }
    }

    /** Whether [board] is otherwise than when it matched, or never did. */
    fun isOtherwiseOn(board: Board): Boolean =
        !isKnown || removedFrom(board).isNotEmpty() || board.all<Footprint>().any { of(it, board) != null }

    /** This after nets were given other [names] to tell them from new ones, which is no change of what is on them. */
    @ChangesWhatWasTaken
    fun withNetsRenamed(names: Map<String, String>): Taken {
        val handles = names.entries.mapNotNull { (old, new) -> nets.find(old)?.let { it to new } }.toMap()
        val renamed = changed.mapValues { (_, part) ->
            part.copy(pads = part.pads.mapValues { (_, nets) -> nets.map { names[it] ?: it } })
        }
        val isFree = handles.values.none { name -> nets.find(name).let { it != null && it !in handles } }
        return Taken(footprints, if (isFree) nets.edited { rename(handles) } else nets, renamed, removed, isKnown)
    }

    /** This for a board that has matched now. */
    @ChangesWhatWasTaken
    fun known(): Taken = Taken(footprints, nets, changed, removed, isKnown = true)

    companion object {
        /** For a board that starts anew: all is as its schematic says. */
        @OptIn(ChangesWhatWasTaken::class)
        val AS_IT_IS: Taken = Taken(emptyMap(), Nets())
    }
}
