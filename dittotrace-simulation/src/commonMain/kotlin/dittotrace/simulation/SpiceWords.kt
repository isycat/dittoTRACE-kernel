package dittotrace.simulation

private inline fun SpiceScanner.runUntil(from: Int, isEndAt: (Int) -> Boolean): Int {
    var at = from
    while (!isEnd(at) && !isEndAt(at)) at++
    return if (at == from) SpiceScanner.NONE else at
}

/** A word: the name or the type of a model. */
internal fun SpiceScanner.word(from: Int): Int = runUntil(from) { text[it] in SpiceScanner.SEPARATORS || lineEnd(it) != SpiceScanner.NONE }

/** The type of a model. Those of VDMOS have two words. */
internal fun SpiceScanner.modelType(at: Int): Int {
    if (startsWith("vdmos", at)) {
        val channel = separator(at + "vdmos".length)
        if (channel != SpiceScanner.NONE && (startsWith("nchan", channel) || startsWith("pchan", channel))) return channel + "nchan".length
    }
    return word(at)
}

/** The name of a parameter. */
internal fun SpiceScanner.name(from: Int): Int = runUntil(from) {
    !(
        text[it] == '_' || text[it].isAsciiLetter() ||
            (it > from && text[it] in '0'..'9')
        )
}

/** The name of a pin, which goes on to the next space. */
internal fun SpiceScanner.pinName(from: Int): Int = if (isCommentStart(from)) SpiceScanner.NONE else runUntil(from) { isSpace(it) }

internal fun SpiceScanner.pastSpaces(from: Int): Int {
    var at = from
    while (isSpace(at)) at++
    return at
}

/** Past a [separator] where there is one. */
internal fun SpiceScanner.pastSeparator(at: Int): Int = separator(at).let { if (it == SpiceScanner.NONE) at else it }

private fun SpiceScanner.bracketed(at: Int, open: Char, close: Char): Int {
    if (isEnd(at) || text[at] != open) return SpiceScanner.NONE
    return text.indexOf(close, at + 1).let { if (it < 0) SpiceScanner.NONE else it + 1 }
}

private fun SpiceScanner.bareValue(from: Int): Int {
    var at = from
    while (!isEnd(at) && text[at] !in SpiceScanner.VALUE_ENDS && maxOf(lineEnd(at), backslashes(at)) == SpiceScanner.NONE) at++
    return at
}

/** The value of a parameter: an expression in braces, a list in square brackets, or a word that may be empty. */
internal fun SpiceScanner.value(at: Int): Int {
    var end = bracketed(at, '{', '}')
    if (end == SpiceScanner.NONE) end = bracketed(at, '[', ']')
    return if (end == SpiceScanner.NONE) bareValue(at) else end
}

/** Past an equals sign, where either side may go on in the next line. */
internal fun SpiceScanner.equalsSign(from: Int): Int {
    var at = pastSpaces(from)
    at = plusLine(at).let { if (it == SpiceScanner.NONE) at else it }
    if (isEnd(at) || text[at] != '=') return SpiceScanner.NONE
    at++
    return pastSpaces(plusLine(at).let { if (it == SpiceScanner.NONE) at else it })
}
