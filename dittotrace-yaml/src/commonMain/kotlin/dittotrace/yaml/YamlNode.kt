package dittotrace.yaml

/**
 * Something in a file: a text, a line of words, a list, or entries with keys. It is only looked at when it is asked for, and is then
 * read straight from the bytes. What does not fit what is asked for stops the reading with a [YamlError].
 */
class YamlNode internal constructor(
    private val lines: YamlLines,
    private val line: Int,
    private val start: Int,
    private val column: Int,
    private val to: Int,
) {
    private val bytes get() = lines.bytes
    private val end get() = if (isEmpty) start else lines.end(line)

    /** Whether nothing is said, as after a key with nothing behind it. */
    val isEmpty: Boolean get() = line >= to

    val isList: Boolean get() = !isEmpty && (lines.isDash(start, end) || bytes[start].toInt() == '['.code)

    /** Whether this has entries with keys. */
    val hasEntries: Boolean get() = !isEmpty && !lines.isDash(start, end) && lines.keyEnd(start, end) >= 0

    /** Whether a text here stands in quotes, and so is no number or the like whatever it looks like. */
    val isQuoted: Boolean get() = !isEmpty && isQuote(start)

    fun fail(reason: String): Nothing = fail(reason, line)

    private fun fail(reason: String, line: Int): Nothing = throw YamlError(reason, lines.number(line))

    /** Calls [use] with each key and what it says. No key can be there twice, but where [mayRepeat] says so. */
    fun entries(mayRepeat: Boolean = false, use: (key: String, node: YamlNode) -> Unit) {
        if (isEmpty) return
        val seen = HashSet<String>()
        var at = line
        while (at < to) {
            val from = if (at == line) start else lines.start(at)
            val end = lines.end(at)
            if (at != line && lines.indent(at) != column) fail("This line is indented wrongly", at)
            val colon = if (lines.isDash(from, end)) -1 else lines.keyEnd(from, end)
            if (colon < 0) fail("There is no key here", at)
            val key = if (isQuote(from)) unquoted(bytes, from, colon, lines.number(at)) else lines.words[from, plainKeyEnd(from, colon)]
            if (!seen.add(key) && !mayRepeat) fail("'$key' is here twice", at)
            val next = after(at, column, mayBeFlat = true)
            use(key, inner(at, lines.skipSpaces(colon + 1, end), next))
            at = next
        }
    }

    private fun plainKeyEnd(from: Int, colon: Int): Int {
        if (bytes[from].toInt().toChar() in REFUSED || lines.isDash(from, colon)) fail("A kind of YAML that these files do not use")
        var end = colon
        while (end > from && bytes[end - 1].toInt() == YamlLines.SPACE) end--
        return end
    }

    /** Calls [use] with each item of the list. */
    fun items(use: (YamlNode) -> Unit) {
        if (isEmpty) return
        if (bytes[start].toInt() == '['.code) return flowItems().forEach(use)
        var at = line
        while (at < to) {
            val from = if (at == line) start else lines.start(at)
            if (at != line && lines.indent(at) != column) fail("This line is indented wrongly", at)
            if (!lines.isDash(from, lines.end(at))) fail("There is no item of a list here", at)
            val next = after(at, column, mayBeFlat = false)
            val inside = lines.skipSpaces(from + 1, lines.end(at))
            use(inner(at, inside, next, column + inside - from))
            at = next
        }
    }

    fun <T> list(read: (YamlNode) -> T): List<T> = ArrayList<T>().also { all -> items { all += read(it) } }

    fun <T> map(read: (YamlNode) -> T): Map<String, T> = LinkedHashMap<String, T>().also { all ->
        entries { key, node -> all[key] = read(node) }
    }

    /** The first line after that at [at] that is no part of what is there, in a list or entries indented by [column]. */
    private fun after(at: Int, column: Int, mayBeFlat: Boolean): Int {
        var next = at + 1
        while (next < to) {
            val indent = lines.indent(next)
            val isInside = indent > column || (mayBeFlat && indent == column && lines.isDash(lines.start(next), lines.end(next)))
            if (!isInside) break
            next++
        }
        return next
    }

    /** What is said at [from] in the line [at], or in the lines from there to [next] where that has nothing but a comment. */
    private fun inner(at: Int, from: Int, next: Int, column: Int = -1): YamlNode {
        if (from < lines.end(at) && bytes[from].toInt() != YamlLines.HASH) {
            // Only an item can have more lines than its first, as only its entries can start behind the dash.
            if (column < 0 && next > at + 1) fail("This goes on in another line", at + 1)
            return YamlNode(lines, at, from, column, next)
        }
        if (next == at + 1) return YamlNode(lines, at + 1, from, 0, at + 1)
        return YamlNode(lines, at + 1, lines.start(at + 1), lines.indent(at + 1), next)
    }

    private fun isQuote(at: Int) = bytes[at].toInt().let { it == YamlLines.QUOTE || it == YamlLines.DOUBLE_QUOTE }

    private fun checkOneLine() {
        if (to > line + 1) fail("This goes on in another line", line + 1)
    }

    fun text(): String {
        if (isEmpty) return ""
        checkOneLine()
        if (isQuote(start)) return unquoted(bytes, start, quoteEnd(), lines.number(line))
        val c = bytes[start].toInt()
        if (c == YamlLines.BAR) return block()
        checkPlain()
        return lines.words[start, lines.plainEnd(start, end)]
    }

    private fun checkPlain() {
        val c = bytes[start].toInt().toChar()
        if (c in REFUSED || c == '[') fail("A kind of YAML that these files do not use")
        if (lines.isDash(start, end)) fail("A list where a text should be")
        if (lines.keyEnd(start, end) >= 0) fail("A key where a text should be")
    }

    private fun quoteEnd(): Int {
        val past = lines.quoteEnd(start, end)
        if (past < 0) fail("The quote is not closed in this line")
        val rest = lines.skipSpaces(past, end)
        if (rest < end && (rest == past || bytes[rest].toInt() != YamlLines.HASH)) fail("There is more after the quote")
        return past
    }

    /** The rows below the line, without what all of them are indented by. */
    private fun block(): String {
        var at = minOf(lines.lineEnd(start) + 1, bytes.size)
        val past = if (line + 1 < lines.count) lines.start(line + 1) - lines.indent(line + 1) else bytes.size
        val rows = ArrayList<String>()
        while (at < past) {
            val end = lines.lineEnd(at)
            rows += bytes.decodeToString(at, if (end > at && bytes[end - 1].toInt() == '\r'.code) end - 1 else end)
            at = end + 1
        }
        val indent = rows.find { it.isNotBlank() }?.let { row -> row.indexOfFirst { it != ' ' } } ?: 0
        val outside = rows.indexOfFirst { it.isNotBlank() && it.indexOfFirst { c -> c != ' ' } < indent }
        val inside = (if (outside < 0) rows else rows.subList(0, outside)).map { it.drop(indent) }
        val text = inside.joinToString("\n")
        return when (bytes[end - 1].toInt()) {
            YamlLines.MINUS -> text.trimEnd('\n')
            YamlLines.PLUS -> if (inside.isEmpty()) "" else text + "\n"
            else -> text.trimEnd('\n').let { if (it.isEmpty()) "" else it + "\n" }
        }
    }

    /** The words of the line. */
    fun line(): LineReader {
        if (isEmpty) fail("Something is missing here")
        checkOneLine()
        if (isQuote(start)) {
            val text = text().encodeToByteArray()
            return LineReader(YamlLines(text, lines.places), text, 0, text.size, lines.places, lines.number(line))
        }
        checkPlain()
        return LineReader(lines, bytes, start, lines.plainEnd(start, end), lines.places, lines.number(line))
    }

    /** Stops where this is the value of a [key] that is not known. */
    fun unknown(key: String): Nothing = fail("'$key' is not understood here", if (isEmpty || start == lines.start(line)) line - 1 else line)

    fun flag(): Boolean = when (text()) {
        "true" -> true
        "false" -> false
        else -> fail("This should be true or false")
    }

    /** The texts of a list, on one line or on several. */
    fun texts(): List<String> = if (isList || isEmpty) list { it.text() } else listOf(text())

    /** The items between brackets, each of them a text. */
    private fun flowItems(): List<YamlNode> {
        checkOneLine()
        val items = ArrayList<YamlNode>()
        var at = lines.skipSpaces(start + 1, end)
        while (at < end && bytes[at].toInt() != ']'.code) {
            val from = at
            if (isQuote(at)) {
                at = lines.quoteEnd(at, end)
                if (at < 0) fail("The quote is not closed in this line")
            } else {
                while (at < end && bytes[at].toInt().toChar() !in "],") at++
            }
            items += YamlNode(YamlLines(bytes.copyOfRange(from, at), lines.places), 0, 0, 0, 1)
            at = lines.skipSpaces(at, end)
            if (at < end && bytes[at].toInt() == ','.code) at = lines.skipSpaces(at + 1, end)
        }
        if (at >= end) fail("The list is not closed in this line")
        return items
    }

    companion object {
        /** Starts of what YAML has beyond what is read here: anchors, tags, folded texts, entries between braces and more. */
        private const val REFUSED = "&*!>%@`{},]"

        /** The whole of a file whose lengths have [places] places after the point. */
        fun of(file: ByteArray, places: Int): YamlNode {
            val lines = YamlLines(file, places)
            val isEmpty = lines.count == 0
            return YamlNode(lines, 0, if (isEmpty) 0 else lines.start(0), if (isEmpty) 0 else lines.indent(0), lines.count)
        }
    }
}
