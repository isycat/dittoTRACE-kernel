package dittotrace.syntax

/** How lines are broken. [COMPACT_TEXT] keeps a text's own lists on one line, as KiCad copies to the clipboard; library tables their rows. */
enum class Layout { PLAIN, COMPACT_TEXT, LIBRARY_TABLE }

/**
 * Writes KiCad's bracketed syntax, laid out as KiCad lays it out: a list starts a line of its own, one tab deeper than
 * the list around it, and points share a line up to its hundredth column.
 */
class SyntaxWriter(private val layout: Layout = Layout.PLAIN, private val sink: ByteSink = ByteSink()) {
    private enum class Last { NOTHING, OPEN, ATOM, CLOSE }

    private var last = Last.NOTHING
    private var depth = 0
    private var column = 0
    private var isBroken = false
    private var isPoint = false

    /** Whether the writer is in a list kept on one line, and the depth it started at. */
    private var isShort = false
    private var shortDepth = 0
    private var isRow = false
    private var rowDepth = 0

    fun open(name: String) {
        val isNextPoint = name == "xy"
        when {
            sink.size == 0 || last == Last.NOTHING -> column++
            (isPoint && isNextPoint && column < POINT_COLUMNS) || isShort || isRow -> {
                sink.byte(' '.code)
                column += 2
            }
            else -> {
                breakLine()
                column++
            }
        }
        sink.byte('('.code)
        isPoint = isNextPoint
        if (layout == Layout.COMPACT_TEXT && name in SHORT_LISTS) {
            isShort = true
            shortDepth = depth
        } else if (layout == Layout.LIBRARY_TABLE && name == "lib") {
            isRow = true
            rowDepth = depth
        }
        depth++
        last = Last.OPEN
        if (name.isNotEmpty()) word(name)
    }

    fun close() {
        depth--
        when {
            isShort -> column++
            isRow && depth == rowDepth -> isRow = false
            last == Last.CLOSE || isBroken -> {
                breakLine()
                column++
                isBroken = false
            }
            else -> column++
        }
        sink.byte(')'.code)
        if (shortDepth == depth) {
            isShort = false
            shortDepth = 0
        }
        last = Last.CLOSE
    }

    private fun breakLine() {
        sink.byte('\n'.code)
        repeat(depth) { sink.byte('\t'.code) }
        column = depth
    }

    private inline fun atom(write: ByteSink.() -> Unit) {
        if (depth > 0 && last != Last.OPEN) {
            when {
                isPoint || column < WRAP_COLUMN -> {
                    sink.byte(' '.code)
                    column++
                }
                isShort || isRow -> sink.byte(' '.code)
                else -> {
                    breakLine()
                    isBroken = true
                }
            }
        }
        val before = sink.size
        sink.write()
        column += sink.size - before
        last = Last.ATOM
    }

    /** A bare word, whose text needs no quotes. */
    fun word(text: String): Unit = atom { bytes(text.encodeToByteArray()) }

    /** [text] in quotes, with KiCad's four escapes. */
    fun string(text: String): Unit = atom {
        byte('"'.code)
        val bytes = text.encodeToByteArray()
        for (b in bytes) {
            when (val c = b.toInt()) {
                '\n'.code -> ascii("\\n")
                '\r'.code -> ascii("\\r")
                '\\'.code, '"'.code -> {
                    byte('\\'.code)
                    byte(c)
                }
                else -> byte(c)
            }
        }
        byte('"'.code)
    }

    fun long(value: Long): Unit = atom { fixed(value, 0) }

    /** [value] / 10^[places], every digit of it. */
    fun units(value: Int, places: Int): Unit = atom { fixed(value.toLong(), places) }

    /** A plain number; one below 0.0001 keeps sixteen places. */
    fun number(value: Double): Unit = atom { number(value) }

    /** A number of ten significant digits, as angles are written. */
    fun tenDigits(value: Double): Unit = atom { significant(value, TEN_DIGITS) }

    /** A number of six significant digits, as scales are written. */
    fun sixDigits(value: Double): Unit = atom { significant(value, SIX_DIGITS) }

    /** The file, ended with a new line. */
    fun finish(): ByteArray {
        sink.byte('\n'.code)
        return sink.toByteArray()
    }

    private companion object {
        const val POINT_COLUMNS = 99
        const val WRAP_COLUMN = 72
        val SHORT_LISTS = setOf("font", "stroke", "fill", "teardrop", "offset", "rotate", "scale")
    }
}

fun SyntaxWriter.flag(value: Boolean): Unit = word(if (value) "yes" else "no")

fun SyntaxWriter.int(value: Int): Unit = long(value.toLong())

inline fun SyntaxWriter.list(name: String, content: SyntaxWriter.() -> Unit) {
    open(name)
    content()
    close()
}
