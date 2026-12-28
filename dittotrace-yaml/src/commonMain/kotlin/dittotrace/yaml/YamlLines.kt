package dittotrace.yaml

/**
 * The lines of a file that hold something: where the first and just past the last mark of each is, and how far it is indented. Blank
 * lines, comments and the rows of texts of several lines are not among them. Lengths in the file have [places] places after the point.
 */
internal class YamlLines(val bytes: ByteArray, val places: Int) {
    private var numbers = IntArray(FIRST_ROOM)
    private var starts = IntArray(FIRST_ROOM)
    private var ends = IntArray(FIRST_ROOM)
    private var indents = IntArray(FIRST_ROOM)
    var count = 0
        private set

    val words = WordTable(bytes)

    init {
        var at = if (startsWith(0, MARK_OF_BYTES)) MARK_OF_BYTES.size else 0
        var number = 1
        while (at < bytes.size) {
            val next = scan(at, number)
            number += rowsBetween(at, next)
            at = next
        }
    }

    fun start(line: Int) = starts[line]
    fun end(line: Int) = ends[line]
    fun indent(line: Int) = indents[line]

    /** What people call the line: its number in the file from one on. */
    fun number(line: Int) = if (count == 0) 1 else numbers[minOf(line, count - 1)]

    private fun startsWith(at: Int, mark: ByteArray) = at + mark.size <= bytes.size && mark.indices.all { bytes[at + it] == mark[it] }

    private fun rowsBetween(from: Int, to: Int): Int {
        var rows = 0
        for (i in from until to) if (bytes[i].toInt() == LINE_END) rows++
        return rows
    }

    fun lineEnd(from: Int): Int {
        var i = from
        while (i < bytes.size && bytes[i].toInt() != LINE_END) i++
        return i
    }

    /** Takes in the line that starts at [from], and gives the start of the next that is not part of it. */
    private fun scan(from: Int, number: Int): Int {
        val past = lineEnd(from)
        var start = from
        while (start < past && bytes[start].toInt() == SPACE) start++
        var end = past
        while (end > start && isBlank(bytes[end - 1].toInt())) end--
        val next = minOf(past + 1, bytes.size)
        if (start == end || bytes[start].toInt() == HASH) return next
        checkLine(start, end, from, number)
        if (start == from && end - start == RULE.size && startsWith(start, RULE)) {
            if (count > 0) throw YamlError("A second document", number)
            return next
        }
        if (count == numbers.size) grow()
        numbers[count] = number
        starts[count] = start
        ends[count] = end
        indents[count] = start - from
        count++
        val block = blockIn(start, end)
        return if (block < 0) next else blockEnd(next, block - from)
    }

    private fun checkLine(start: Int, end: Int, from: Int, number: Int) {
        if (bytes[start].toInt() == TAB) throw YamlError("A tab where only spaces can indent", number)
        if (start == from && CONFLICTS.any { startsWith(start, it) } && end - start >= CONFLICTS[0].size) {
            throw YamlError("Two versions of the file were not merged", number)
        }
    }

    private fun grow() {
        val size = count * 2
        numbers = numbers.copyOf(size)
        starts = starts.copyOf(size)
        ends = ends.copyOf(size)
        indents = indents.copyOf(size)
    }

    /** Where the key or the dash is whose text follows in rows below the line; -1 where the line does not end in the mark for that. */
    private fun blockIn(start: Int, end: Int): Int {
        val last = bytes[end - 1].toInt()
        val mark = when (last) {
            BAR -> end - 1
            PLUS, MINUS -> end - 2
            else -> return -1
        }
        if (mark < start || bytes[mark].toInt() != BAR) return -1
        var at = start
        var dash = start
        while (isDash(at, end)) {
            dash = at
            at = skipSpaces(at + 1, end)
        }
        val key = keyEnd(at, end)
        val text = if (key < 0) at else skipSpaces(key + 1, end)
        return if (text != mark) {
            -1
        } else if (key < 0) {
            dash
        } else {
            at
        }
    }

    private fun blockEnd(from: Int, indent: Int): Int {
        var at = from
        while (at < bytes.size) {
            val past = lineEnd(at)
            var start = at
            while (start < past && bytes[start].toInt() == SPACE) start++
            val isEmpty = (start until past).all { isBlank(bytes[it].toInt()) }
            if (!isEmpty && start - at <= indent) return at
            at = minOf(past + 1, bytes.size)
        }
        return at
    }

    fun isDash(at: Int, end: Int) = at < end && bytes[at].toInt() == MINUS && (at + 1 == end || bytes[at + 1].toInt() == SPACE)

    fun skipSpaces(from: Int, end: Int): Int {
        var at = from
        while (at < end && bytes[at].toInt() == SPACE) at++
        return at
    }

    /** Where the colon after the key at [from] is; -1 where there is no key. */
    fun keyEnd(from: Int, end: Int): Int {
        if (from >= end) return -1
        if (isQuote(bytes[from].toInt())) return quoteEnd(from, end).let { if (isColon(it, end)) it else -1 }
        return plainKeyEnd(from, end)
    }

    private fun plainKeyEnd(from: Int, end: Int): Int {
        for (at in from until end) {
            val c = bytes[at].toInt()
            if (c == COLON && isColon(at, end)) return at
            if (c == HASH && at > from && bytes[at - 1].toInt() == SPACE) return -1
        }
        return -1
    }

    private fun isColon(at: Int, end: Int) =
        at in 0 until end && bytes[at].toInt() == COLON && (at + 1 == end || bytes[at + 1].toInt() == SPACE)

    /** Just past the quote that ends the text whose first quote is at [from]; -1 where it does not end in the line. */
    fun quoteEnd(from: Int, end: Int): Int {
        val quote = bytes[from].toInt()
        var at = from + 1
        while (at < end) {
            val c = bytes[at].toInt()
            when {
                c == ESCAPE && quote == DOUBLE_QUOTE -> at++
                c == quote && quote == QUOTE && at + 1 < end && bytes[at + 1].toInt() == QUOTE -> at++
                c == quote -> return at + 1
            }
            at++
        }
        return -1
    }

    /** The end of what stands without quotes from [from] on, before a comment and the spaces at its end. */
    fun plainEnd(from: Int, end: Int): Int {
        for (at in from + 1 until end) {
            if (bytes[at].toInt() != HASH || bytes[at - 1].toInt() != SPACE) continue
            var last = at
            while (last > from && bytes[last - 1].toInt() == SPACE) last--
            return last
        }
        return end
    }

    companion object {
        private const val FIRST_ROOM = 1024
        const val LINE_END = '\n'.code
        const val SPACE = ' '.code
        const val TAB = '\t'.code
        const val HASH = '#'.code
        const val COLON = ':'.code
        const val BAR = '|'.code
        const val PLUS = '+'.code
        const val MINUS = '-'.code
        const val QUOTE = '\''.code
        const val DOUBLE_QUOTE = '"'.code
        const val ESCAPE = '\\'.code
        private val MARK_OF_BYTES = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        private val RULE = "---".encodeToByteArray()

        /** What Git writes where it could not merge. */
        private val CONFLICTS = listOf("<<<<<<<", "=======", ">>>>>>>", "|||||||").map { it.encodeToByteArray() }

        fun isQuote(c: Int) = c == QUOTE || c == DOUBLE_QUOTE

        fun isBlank(c: Int) = c == SPACE || c == TAB || c == '\r'.code
    }
}
