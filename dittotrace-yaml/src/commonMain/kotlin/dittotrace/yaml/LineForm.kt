package dittotrace.yaml

/** One thing that a line can say: a [word] and what is after it, or for one of the first in the line only that. */
class LineSlot<T : Any> internal constructor(
    /** The word, or for one without it what the documentation calls it. */
    val word: String,
    val kind: ValueKind<T>,
    internal val index: Int,
) {
    internal fun write(line: LineWriter, value: Any) {
        val write = kind.write

        @Suppress("UNCHECKED_CAST") // Only a value of this kind can be set for the slot.
        line.write(value as T)
    }

    internal fun read(line: LineReader): T {
        val read = kind.read
        return line.read()
    }
}

/**
 * The form of one kind of line, which its reader, its writer and the documentation share: the word it starts with, if any, what always
 * follows, and the words that can follow then, each once. They are written in the order they are listed in and read in any order. Where
 * the line is a run it ends in places, of which one after a `~` is the middle of the arc to the next.
 */
open class LineForm(val start: String = "", val isRun: Boolean = false) {
    internal val firstSlots = ArrayList<LineSlot<*>>()
    internal val otherSlots = ArrayList<LineSlot<*>>()
    internal val lastSlots = ArrayList<LineSlot<*>>()
    private val byWord = HashMap<String, LineSlot<*>>()

    internal val slotCount: Int get() = firstSlots.size + otherSlots.size + lastSlots.size

    /** Something that every such line says, right after its start. */
    fun <T : Any> first(name: String, kind: ValueKind<T>): LineSlot<T> = LineSlot(name, kind, slotCount).also { firstSlots += it }

    /** A word that the line can have, with what stands after it. */
    fun <T : Any> word(word: String, kind: ValueKind<T>): LineSlot<T> = added(otherSlots, word, kind)

    /** A word that is written after all others, whenever those were listed. */
    fun <T : Any> lastWord(word: String, kind: ValueKind<T>): LineSlot<T> = added(lastSlots, word, kind)

    private fun <T : Any> added(slots: MutableList<LineSlot<*>>, word: String, kind: ValueKind<T>) = LineSlot(word, kind, slotCount).also {
        slots += it
        check(byWord.put(word, it) == null) { "$word is there twice" }
    }

    /** A word with nothing after it. */
    fun word(word: String): LineSlot<Unit> = word(word, ValueKind.NONE)

    internal fun find(word: String): LineSlot<*>? = byWord[word]

    /** How such a line is written, as the documentation shows it. */
    val usage: String get() = buildList {
        if (start.isNotEmpty()) add(start)
        firstSlots.mapTo(this) { it.word }
        (otherSlots + lastSlots).mapTo(this) { "[${it.word} ${it.kind.label}".trimEnd() + "]" }
        if (isRun) add("x,y [~]x,y …")
    }.joinToString(" ")
}
