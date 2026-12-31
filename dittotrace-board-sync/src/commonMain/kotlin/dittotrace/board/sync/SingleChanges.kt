package dittotrace.board.sync

import dittotrace.board.Footprint
import dittotrace.model.Severity

/**
 * Names one change that an update makes, so that it can be chosen by itself. It is the same each time that the same board and
 * schematic are compared. [of] says what is changed, which is the id of a footprint for most, and [detail] what of it.
 */
data class ChangeId(val kind: Kind, val of: String, val detail: String = "") {
    enum class Kind { ADD_PART, REMOVE_PART, FOOTPRINT, REFERENCE, VALUE, FIELD, ATTRIBUTE, NET, GROUP, VARIANT, UNIT, PIN, OTHER }
}

/** A change that can be made or left, and all that is done with it, in words. */
data class SingleChange(val id: ChangeId, val texts: List<String>, val effect: ChangeEffect = ChangeEffect.FLOWS)

/** A line about something that an update did or could not do. What it did is of severity [Severity.IGNORED], and is a part of [change]. */
data class UpdateNote(
    val severity: Severity,
    val text: String,
    val change: ChangeId? = null,
    val effect: ChangeEffect = ChangeEffect.FLOWS,
)

/** This for a board that has never matched. What it says else of its effect is more to the point. */
internal fun UpdateNote.withoutAuthor(): UpdateNote = copy(effect = maxOf(effect, ChangeEffect.NO_AUTHOR))

/** The changes that these are about, each once. What only follows from others is not among them. */
fun List<UpdateNote>.changes(): List<SingleChange> = filter { it.change != null }.groupBy { checkNotNull(it.change) }.map { (id, notes) ->
    SingleChange(id, notes.map { it.text }, notes.maxOf { it.effect })
}

/** Notes what an update does, and says whether something [isChosen] at all. */
internal open class UpdateNotes(private val chosen: (ChangeId) -> Boolean) {
    val notes = ArrayList<UpdateNote>()

    /** Whether something was left as it was because it was not chosen. */
    var hasLeft = false

    /** The change that all that is done now is a part of. */
    private var whole: ChangeId? = null

    /** Something that follows from what was chosen. */
    fun did(text: String) {
        notes += UpdateNote(Severity.IGNORED, text, whole)
    }

    /** Notes that the change [id], which was made, has [effect]. */
    fun mark(id: ChangeId, effect: ChangeEffect) {
        for (i in notes.indices) if (notes[i].change == id && notes[i].effect < effect) notes[i] = notes[i].copy(effect = effect)
    }

    fun warn(text: String) {
        notes += UpdateNote(Severity.WARNING, text)
    }

    fun fail(text: String) {
        notes += UpdateNote(Severity.ERROR, text)
    }

    fun isChosen(id: ChangeId): Boolean = whole != null || chosen(id)

    /** Whether the change [id] is to be made. It is noted as made then. */
    fun wants(id: ChangeId, text: String): Boolean {
        if (!isChosen(id)) {
            hasLeft = true
            return false
        }
        notes += UpdateNote(Severity.IGNORED, text, whole ?: id)
        return true
    }

    /** Does [action], all of which is a part of the change [id] where that is given. */
    fun <T> within(id: ChangeId?, action: () -> T): T {
        val before = whole
        whole = id ?: before
        return try {
            action()
        } finally {
            whole = before
        }
    }
}

/** The change of [kind] to this footprint. */
internal fun Footprint.change(kind: ChangeId.Kind, detail: String = ""): ChangeId = ChangeId(kind, id.toString(), detail)
