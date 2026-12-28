package dittotrace.files

import dittotrace.geometry.Point
import dittotrace.syntax.ByteSink
import dittotrace.syntax.Token

fun KicadReader.point(): Point = Point(length(), length())

fun KicadReader.onlyPoint(): Point = point().also { close() }

/** Reads the content of a file, written in base 64, to the end of the list. */
fun KicadReader.onlyBase64(): ByteArray = readBase64(Token.CLOSE)

/** Reads the content of a file, written in base 64 between bars. */
fun KicadReader.barredBase64(): ByteArray = readBase64(Token.BAR)

/** Whether `|` stands on its own, as it does since files hold others. */
fun KicadReader.knowBars(known: Boolean) {
    syntax.hasBars = known
}

/** Reads a text or a number, as it is written. */
fun KicadReader.anyText(): String {
    next()
    if (token == Token.OPEN || token == Token.CLOSE || token == Token.END) fail("a text is needed here")
    return syntax.text()
}

/** The current token as a text a name can be: not a number that is not quoted. */
fun KicadReader.currentName(): String {
    if (token != Token.WORD && token != Token.STRING) fail("a text is needed here")
    return syntax.text()
}

/** Reads a text. */
fun KicadReader.text(): String {
    next()
    return currentName()
}
