package dittotrace.files

import dittotrace.syntax.Token

/** Reads the lists up to the end of the one the reader is in. [read] is given the first word of each, and reads the rest. */
inline fun KicadReader.lists(read: (Word) -> Unit) {
    next()
    restOfLists(read)
}

/** As [lists], with the first token read already. */
inline fun KicadReader.restOfLists(read: (Word) -> Unit) {
    while (token != Token.CLOSE) {
        if (token != Token.OPEN) fail("a list is needed here")
        next()
        read(word ?: fail("an unknown list"))
        next()
    }
}

/** Reads the first word of the next list, or a word that stands alone; false at the end of the list the reader is in. */
fun KicadReader.nextPart(): Boolean {
    if (next() == Token.CLOSE) return false
    isList = token == Token.OPEN
    if (isList) next()
    return true
}

/** As [lists], where words can stand between the lists. */
inline fun KicadReader.parts(read: (Word) -> Unit) {
    while (nextPart()) read(word ?: unexpected())
}

/** Passes over the rest of the lists deeper than [depth], as after an error in one of them. */
fun KicadReader.leave(depth: Int) {
    while (syntax.depth > depth) if (next() == Token.END) fail("the file ends in the middle of a list")
}

fun KicadReader.unexpected(): Nothing = fail("${currentText()} has no place here")

/** Reads the bracket and the first word of a list. */
fun KicadReader.open(): Word {
    expect(Token.OPEN)
    next()
    return word ?: fail("an unknown list")
}

fun KicadReader.open(word: Word) {
    if (open() != word) fail("a list of ${word.spelling} is needed here")
}
