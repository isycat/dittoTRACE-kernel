package dittotrace.files

import dittotrace.model.Uuid
import dittotrace.syntax.Keywords
import dittotrace.syntax.SyntaxReader
import dittotrace.syntax.Token
import kotlin.random.Random

/**
 * Reads a file of KiCad's from its lists. [places] is how many decimal places of a millimetre its lengths have. Where a
 * file breaks its rules, reading stops with a [dittotrace.syntax.SyntaxError]. A length past [longest] is read as that. What has no id in
 * the file gets one from [random].
 */
class KicadReader(
    bytes: ByteArray,
    private val places: Int,
    private val longest: Int = LONGEST,
    internal val random: Random = Random.Default,
) {
    internal val syntax = SyntaxReader(bytes, Word.KEYWORDS, hasBars = false)
    internal val used = HashSet<Uuid>()

    /** The version the file says it is written in, a date as a number. */
    var version: Int = 0

    /** What was left out of what the file holds because it could not be read. */
    val warnings: MutableList<String> = mutableListOf()

    val token: Token get() = syntax.token

    /** The word the current token is, null for any other. */
    val word: Word? get() = if (syntax.keyword == Keywords.NONE) null else WORDS[syntax.keyword]

    /** Reads the next token. The file must not end inside a list. */
    fun next(): Token {
        val token = syntax.next()
        if (token == Token.END && depth > 0) fail("a list with no closing bracket")
        return token
    }

    fun fail(reason: String): Nothing = syntax.fail(reason)

    fun expect(token: Token) {
        if (next() != token) fail("$token is needed here")
    }

    /** Reads the end of the current list. */
    fun close(): Unit = expect(Token.CLOSE)

    /** Whether the word last read by [parts] is the first of a list, and does not stand alone. */
    var isList: Boolean = false
        internal set

    /** How many lists the reader is in. */
    val depth: Int get() = syntax.depth

    /** Passes over the list the reader is in. */
    fun skip(): Unit = syntax.skipList()

    /** The current token as a text, whether it is quoted or not. */
    fun currentText(): String = syntax.text()

    fun currentDouble(): Double = syntax.double()

    fun currentInt(): Int {
        if (token != Token.NUMBER) fail("a whole number is needed here")
        return syntax.int()
    }

    fun currentLength(): Int = syntax.units(places, longest)

    internal fun readBase64(last: Token): ByteArray {
        val digits = dittotrace.syntax.ByteSink()
        while (next() != last) {
            if (token == Token.OPEN || token == Token.END) fail("the content of a file is needed here")
            syntax.copyTo(digits)
        }
        return decodeBase64(digits.toByteArray()) ?: fail("this is not base 64")
    }

    private companion object {
        val WORDS = Word.entries

        /** The longest length whose diagonal is still a coordinate. */
        const val LONGEST = (Int.MAX_VALUE * 0.7071).toInt()
    }
}
