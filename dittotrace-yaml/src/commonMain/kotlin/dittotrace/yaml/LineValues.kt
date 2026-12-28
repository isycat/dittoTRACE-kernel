package dittotrace.yaml

/** What one line of a [form] says. The same instance can be used for one line after another. */
class LineValues(private val form: LineForm) {
    private val said = arrayOfNulls<Any>(form.slotCount)

    fun clear(): LineValues {
        said.fill(null)
        return this
    }

    val isEmpty: Boolean get() = said.all { it == null }

    /** All that is said now, to be compared or kept while this goes on to another line. */
    fun said(): List<Any?> = said.toList()

    /** Whether [other], which is of the same form, says just the same. */
    fun saysSameAs(other: LineValues): Boolean = said.contentEquals(other.said)

    /** What the line says for [slot]; null where it does not say it. */
    operator fun <T : Any> get(slot: LineSlot<T>): T? {
        @Suppress("UNCHECKED_CAST") // Only a value of its kind can be set for a slot.
        return said[slot.index] as T?
    }

    operator fun <T : Any> set(slot: LineSlot<T>, value: T?) {
        said[slot.index] = value
    }

    operator fun contains(slot: LineSlot<*>): Boolean = said[slot.index] != null

    /** Says [value] if it is not the [usual] one. */
    fun <T : Any> say(slot: LineSlot<T>, value: T?, usual: T) {
        said[slot.index] = if (value == usual) null else value
    }

    /** Says a word without anything after it, if [isSo]. */
    fun say(slot: LineSlot<Unit>, isSo: Boolean) {
        said[slot.index] = if (isSo) Unit else null
    }

    internal fun write(line: LineWriter) {
        if (form.start.isNotEmpty()) line.word(form.start)
        for (slot in form.firstSlots) slot.write(line, checkNotNull(said[slot.index]) { "a line without its ${slot.word}" })
        line.words(form.otherSlots)
        line.words(form.lastSlots)
    }

    private fun LineWriter.words(slots: List<LineSlot<*>>) {
        for (slot in slots) {
            val value = said[slot.index] ?: continue
            word(slot.word)
            slot.write(this, value)
        }
    }

    internal fun read(line: LineReader) {
        clear()
        if (form.start.isNotEmpty() && !line.skip(form.start)) line.fail("There should be '${form.start}'")
        for (slot in form.firstSlots) said[slot.index] = slot.read(line)
        while (!line.isAtEnd && !(form.isRun && line.isAtNumber)) {
            val word = line.word()
            val slot = form.find(word) ?: line.fail("'$word' is not understood here. The line is: ${form.usage}")
            if (slot in this) line.fail("'$word' is here twice")
            said[slot.index] = slot.read(line)
        }
    }
}

/** Appends what [values] say in the order of their form. */
fun LineWriter.write(values: LineValues): LineWriter = also { values.write(it) }

/** Reads into [values] what the line says, up to its end or, where it is a run, to its places. */
fun LineReader.read(values: LineValues): LineValues = values.also { it.read(this) }
