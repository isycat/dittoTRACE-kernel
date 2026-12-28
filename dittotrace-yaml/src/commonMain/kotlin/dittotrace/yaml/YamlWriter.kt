package dittotrace.yaml

import dittotrace.syntax.ByteSink

/**
 * Writes a file entry by entry. The same calls always give the same bytes. What has nothing in it is left out, and lengths have
 * [places] places after the point.
 */
class YamlWriter(private val places: Int) {
    private val sink = ByteSink()
    private val line = LineWriter(sink, places)
    private var indent = 0
    private var isItem = false

    private fun startLine() {
        repeat(if (isItem) indent - STEP else indent) { sink.byte(' '.code) }
        if (isItem) sink.ascii("- ")
        isItem = false
    }

    private fun startEntry(key: String) {
        startLine()
        if (isPlainKey(key)) sink.text(key) else sink.quoted(key)
        sink.byte(':'.code)
    }

    fun text(key: String, value: String) {
        startEntry(key)
        sink.byte(' '.code)
        value(value)
    }

    /** The words of the line that [write] writes, where it writes any. */
    fun line(key: String, write: LineWriter.() -> Unit) {
        val before = sink.size
        val wasItem = isItem
        startEntry(key)
        sink.byte(' '.code)
        if (!line(write)) undo(before, wasItem)
    }

    /** A list of texts on one line, where there are any. */
    fun texts(key: String, values: Collection<String>, isKeptEmpty: Boolean = false) {
        if (values.isEmpty() && !isKeptEmpty) return
        startEntry(key)
        sink.byte(' '.code)
        flow(values)
    }

    private fun flow(values: Collection<String>) {
        sink.byte('['.code)
        var isFirst = true
        for (value in values) {
            if (!isFirst) sink.ascii(", ")
            isFirst = false
            if (isPlain(value) && !looksTyped(value) && value.none { it in FLOW_MARKS }) sink.text(value) else sink.quoted(value)
        }
        sink.ascii("]\n")
    }

    /** An item that is a list of texts on one line. */
    fun textsItem(values: Collection<String>) = lead { flow(values) }

    /** What [write] writes, below [key]: entries or items. */
    fun section(key: String, write: YamlWriter.() -> Unit) {
        val before = sink.size
        val wasItem = isItem
        startEntry(key)
        sink.byte('\n'.code)
        val start = sink.size
        indent += STEP
        write()
        indent -= STEP
        if (sink.size == start) undo(before, wasItem)
    }

    /** A list below [key], each item written by [write]. */
    fun <T> list(key: String, values: Iterable<T>, write: YamlWriter.(T) -> Unit) {
        section(key) { for (value in values) write(value) }
    }

    /** An item that is made of the entries that [write] writes. */
    fun item(write: YamlWriter.() -> Unit) {
        indent += STEP
        isItem = true
        write()
        check(!isItem) { "an item without entries" }
        indent -= STEP
    }

    fun textItem(value: String) = lead { value(value) }

    fun lineItem(write: LineWriter.() -> Unit) = lead { check(line(write)) { "an item without words" } }

    private inline fun lead(write: () -> Unit) {
        indent += STEP
        isItem = true
        startLine()
        write()
        indent -= STEP
    }

    private fun undo(size: Int, wasItem: Boolean) {
        sink.cut(size)
        isItem = wasItem
    }

    private fun line(write: LineWriter.() -> Unit): Boolean {
        line.begin()
        line.write()
        if (line.isEmpty) return false
        sink.byte('\n'.code)
        return true
    }

    private fun value(text: String) {
        when {
            isPlain(text) && !looksTyped(text) -> sink.text(text)
            isBlock(text) -> return block(text)
            else -> sink.quoted(text)
        }
        sink.byte('\n'.code)
    }

    /** Whether [text] has several lines that can stand as they are. */
    private fun isBlock(text: String): Boolean = '\n' in text && text[0] != ' ' && text[0] != '\n' && !text.endsWith("\n\n") &&
        text.none { it != '\n' && (isUnprinted(it) || it.isSurrogate()) } && text.split('\n').none { it.endsWith(' ') }

    private fun block(text: String) {
        sink.ascii(if (text.endsWith('\n')) "|\n" else "|-\n")
        for (row in text.removeSuffix("\n").split('\n')) {
            if (row.isNotEmpty()) {
                repeat(indent + STEP) { sink.byte(' '.code) }
                sink.text(row)
            }
            sink.byte('\n'.code)
        }
    }

    /** How many bytes there are so far. */
    val size: Int get() = sink.size

    fun toByteArray(): ByteArray = sink.toByteArray()

    private companion object {
        const val STEP = 2
        const val FLOW_MARKS = ",[]{}"
    }
}

fun YamlWriter.flag(key: String, value: Boolean) = line(key) { word(if (value) "true" else "false") }
