package dittotrace.simulation

/** Text that breaks SPICE's own rules, at a place in the source. */
internal class SpiceSyntaxProblem(val at: Int, message: String) : Exception(message)

/**
 * Finds the parts of SPICE source. Each function takes the place where a part would start and gives the place where it ends,
 * or [NONE] where there is no such part. A line goes on in the next one that starts with a plus, or after two backslashes;
 * `;`, `$` and `//` start a comment.
 */
internal class SpiceScanner(val text: String) {
    fun isEnd(at: Int): Boolean = at >= text.length

    /** The end of the line at [at]: its line break, or the end of the text. */
    fun lineEnd(at: Int): Int = when {
        isEnd(at) -> at
        text[at] == '\n' -> at + 1
        text[at] == '\r' && at + 1 < text.length && text[at + 1] == '\n' -> at + 2
        else -> NONE
    }

    private fun isCommentStart(at: Int) = !isEnd(at) && (text[at] == ';' || text[at] == '$' || text.startsWith("//", at))

    /** A comment to the end of its line. */
    fun comment(at: Int): Int = if (isCommentStart(at)) pastLine(at) else NONE

    /** Past the next line break, whatever stands before it. */
    private fun pastLine(at: Int): Int = text.indexOf('\n', at).let { if (it < 0) text.length else it + 1 }

    private fun lineOrCommentEnd(at: Int): Int = lineEnd(at).let { if (it == NONE) comment(at) else it }

    /** The end of a line that does not go on in the next one. */
    fun newline(at: Int): Int {
        val end = lineOrCommentEnd(at)
        return if (end != NONE && !isEnd(end) && text[end] == '+') NONE else end
    }

    /** Past the next [newline], whatever stands before it. */
    fun pastNewline(from: Int): Int {
        var at = from
        while (true) {
            val end = newline(at)
            if (end != NONE) return end
            at++
        }
    }

    private fun run(from: Int, characters: String): Int {
        var at = from
        while (!isEnd(at) && text[at] in characters) at++
        return at
    }

    /** A line that is a comment as a whole, after its star. */
    fun commentLine(at: Int): Int {
        val star = run(at, SEPARATORS)
        return if (!isEnd(star) && text[star] == '*') pastLine(star) else NONE
    }

    private fun backslashes(at: Int) = if (text.startsWith("\\\\", at)) lineEnd(run(at + 2, TRAILING)) else NONE

    private fun commentWithBackslashes(from: Int): Int {
        if (!isCommentStart(from)) return NONE
        var at = from + if (text[from] == '/') 2 else 1
        while (lineEnd(at) == NONE) {
            val end = backslashes(at)
            if (end != NONE) return end
            at++
        }
        return NONE
    }

    private fun plusLine(from: Int): Int {
        var at = lineOrCommentEnd(from)
        if (at == NONE || at == from) return NONE
        var next = commentLine(at)
        while (next != NONE) {
            at = next
            next = commentLine(at)
        }
        at = run(at, " \t")
        return if (!isEnd(at) && text[at] == '+') at + 1 else NONE
    }

    private fun continuation(from: Int): Int {
        val at = run(from, SEPARATORS)
        var end = backslashes(at)
        if (end == NONE) end = commentWithBackslashes(at)
        if (end == NONE) end = plusLine(at)
        return if (end == NONE) NONE else run(end, SEPARATORS)
    }

    /** What stands between two words: spaces, brackets, commas, equals signs and breaks of a line that goes on. */
    fun separator(from: Int): Int {
        var at = NONE
        var next = continuation(from)
        while (next != NONE) {
            at = next
            next = continuation(at)
        }
        if (at != NONE) return at
        return run(from, SEPARATORS).let { if (it == from) NONE else it }
    }

    /** Past a [separator] where there is one. */
    fun pastSeparator(at: Int): Int = separator(at).let { if (it == NONE) at else it }

    /** A word: the name or the type of a model. */
    fun word(from: Int): Int = runUntil(from) { text[it] in SEPARATORS || lineEnd(it) != NONE }

    /** The type of a model. Those of VDMOS have two words. */
    fun modelType(at: Int): Int {
        if (startsWith("vdmos", at)) {
            val channel = separator(at + "vdmos".length)
            if (channel != NONE && (startsWith("nchan", channel) || startsWith("pchan", channel))) return channel + "nchan".length
        }
        return word(at)
    }

    /** The name of a parameter. */
    fun name(from: Int): Int = runUntil(from) { !(text[it] == '_' || text[it].isAsciiLetter() || (it > from && text[it] in '0'..'9')) }

    /** The name of a pin, which goes on to the next space. */
    fun pinName(from: Int): Int = if (isCommentStart(from)) NONE else runUntil(from) { isSpace(it) }

    private inline fun runUntil(from: Int, isEndAt: (Int) -> Boolean): Int {
        var at = from
        while (!isEnd(at) && !isEndAt(at)) at++
        return if (at == from) NONE else at
    }

    fun isSpace(at: Int): Boolean = !isEnd(at) && text[at] in " \t\n\r\u000b\u000c"

    fun pastSpaces(from: Int): Int {
        var at = from
        while (isSpace(at)) at++
        return at
    }

    fun startsWith(word: String, at: Int): Boolean = text.startsWith(word, at, ignoreCase = true)

    private fun bracketed(at: Int, open: Char, close: Char): Int {
        if (isEnd(at) || text[at] != open) return NONE
        return text.indexOf(close, at + 1).let { if (it < 0) NONE else it + 1 }
    }

    /** The value of a parameter: an expression in braces, a list in square brackets, or a word that may be empty. */
    fun value(at: Int): Int {
        var end = bracketed(at, '{', '}')
        if (end == NONE) end = bracketed(at, '[', ']')
        return if (end == NONE) bareValue(at) else end
    }

    private fun bareValue(from: Int): Int {
        var at = from
        while (!isEnd(at) && text[at] !in VALUE_ENDS && lineEnd(at) == NONE && backslashes(at) == NONE) at++
        return at
    }

    /** Past an equals sign, where either side may go on in the next line. */
    fun equalsSign(from: Int): Int {
        var at = pastSpaces(from)
        at = plusLine(at).let { if (it == NONE) at else it }
        if (isEnd(at) || text[at] != '=') return NONE
        at++
        return pastSpaces(plusLine(at).let { if (it == NONE) at else it })
    }

    companion object {
        const val NONE = -1
        private const val SEPARATORS = " \t=(),"
        private const val TRAILING = " \t\u000b\u000c"
        private const val VALUE_ENDS = " \t=(),;"
    }
}
