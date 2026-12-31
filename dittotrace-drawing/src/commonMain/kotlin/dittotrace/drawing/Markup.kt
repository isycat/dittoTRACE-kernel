package dittotrace.drawing

/** A part of a line of text. */
sealed interface Markup {
    /** The characters from [start] up to [end] of the line. A [isLink] is a web address. */
    data class Run(val start: Int, val end: Int, val isLink: Boolean = false) : Markup

    /** What stands between `_{`, `^{` or `~{` and its brace. */
    data class Group(val kind: Kind, val parts: List<Markup>) : Markup

    enum class Kind(val mark: Char) {
        SUBSCRIPT('_'),
        SUPERSCRIPT('^'),
        OVERBAR('~'),
    }
}

/** The parts of a [line]. A group without its closing brace is plain text, and an empty group is left out. */
fun parseMarkup(line: String): List<Markup> = when {
    line.isEmpty() -> emptyList()
    '{' !in line && "http" !in line -> listOf(Markup.Run(0, line.length))
    else -> MarkupParser(line).parse()
}

private class MarkupParser(private val line: String) {
    /** For each place, the end of a group whose content goes on from there, or -1 where no brace closes it. */
    private val closes = IntArray(line.length + 2).also { closes ->
        for (i in line.length..line.length + 1) closes[i] = -1
        for (i in line.length - 1 downTo 0) {
            closes[i] = when {
                line[i] == '}' -> i + 1
                kindAt(i) != null && closes[i + 2] >= 0 -> closes[closes[i + 2]]
                else -> closes[braceEnd(i)]
            }
        }
    }

    fun parse(): List<Markup> {
        val parts = mutableListOf<Markup>()
        var i = 0
        while (i < line.length) {
            val linkEnd = if (isGroup(i)) i else linkEnd(i)
            when {
                isGroup(i) -> i = parts.addGroup(i)
                linkEnd > i -> {
                    parts += Markup.Run(i, linkEnd, isLink = true)
                    i = linkEnd
                }
                else -> {
                    val start = i
                    while (i < line.length && !isGroup(i) && linkEnd(i) == i) i++
                    parts += Markup.Run(start, i)
                }
            }
        }
        return parts
    }

    private fun MutableList<Markup>.addGroup(at: Int): Int {
        val parts = mutableListOf<Markup>()
        var i = at + 2
        while (line[i] != '}') {
            if (isGroup(i)) {
                i = parts.addGroup(i)
            } else {
                val start = i
                while (line[i] != '}' && !isGroup(i)) i = braceEnd(i)
                parts += Markup.Run(start, i)
            }
        }
        if (parts.isNotEmpty()) add(Markup.Group(checkNotNull(kindAt(at)), parts))
        return i + 1
    }

    private fun isGroup(i: Int): Boolean = kindAt(i) != null && closes[i + 2] >= 0

    private fun kindAt(i: Int): Markup.Kind? =
        if (i + 1 < line.length && line[i + 1] == '{') Markup.Kind.entries.find { it.mark == line[i] } else null

    /** The place after `{name}`, as escaped characters are written, or after the one character there. */
    private fun braceEnd(i: Int): Int {
        if (line[i] != '{' || i + 1 >= line.length || !(line[i + 1].isNameLetter())) return i + 1
        var end = i + 1
        while (end < line.length && (line[end].isNameLetter() || line[end] in '0'..'9')) end++
        return if (end < line.length && line[end] == '}') end + 1 else i + 1
    }

    /** Where the web address at [i] ends, or [i] where there is none. */
    private fun linkEnd(i: Int): Int {
        if (line[i] != 'h') return i
        val start = LINK_STARTS.find { line.startsWith(it, i) } ?: return i
        val space = line.indexOf(' ', i)
        val end = if (space < 0) line.length else space
        return if (end > i + start.length) end else i
    }

    private fun Char.isNameLetter() = this in 'a'..'z' || this in 'A'..'Z' || this == '_'
}

private val LINK_STARTS = listOf("http://", "https://")
