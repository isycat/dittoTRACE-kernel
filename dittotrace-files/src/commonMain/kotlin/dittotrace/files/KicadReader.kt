package dittotrace.files

import dittotrace.drawing.Color
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.syntax.Keywords
import dittotrace.syntax.SyntaxReader
import dittotrace.syntax.Token

/**
 * Reads a file of KiCad's from its lists. [places] is how many decimal places of a millimetre its lengths have. Where a
 * file breaks its rules, reading stops with a [dittotrace.syntax.SyntaxError]. A length past [longest] is read as that.
 */
class KicadReader(bytes: ByteArray, private val places: Int, private val longest: Int = LONGEST) {
    private val syntax = SyntaxReader(bytes, Word.KEYWORDS, hasBars = false)
    private val used = HashSet<Uuid>()

    /** The version the file says it is written in, a date as a number. */
    var version: Int = 0

    /** What was left out of what the file holds because it could not be read. */
    val warnings: MutableList<String> = mutableListOf()

    val token: Token get() = syntax.token

    /** The word the current token is, null for any other. */
    val word: Word? get() = if (syntax.keyword == Keywords.NONE) null else WORDS[syntax.keyword]

    fun next(): Token = syntax.next()

    fun fail(reason: String): Nothing = syntax.fail(reason)

    /** Whether `|` stands on its own, as it does since files hold others. */
    fun knowBars(known: Boolean) {
        syntax.hasBars = known
    }

    fun expect(token: Token) {
        if (next() != token) fail("$token is needed here")
    }

    /** Reads the end of the current list. */
    fun close(): Unit = expect(Token.CLOSE)

    /** Reads the bracket and the first word of a list. */
    fun open(): Word {
        expect(Token.OPEN)
        next()
        return word ?: fail("an unknown list")
    }

    fun open(word: Word) {
        if (open() != word) fail("a list of ${word.spelling} is needed here")
    }

    /** Reads the lists up to the end of the one the reader is in. [read] is given the first word of each, and reads the rest. */
    inline fun lists(read: (Word) -> Unit) {
        next()
        restOfLists(read)
    }

    /** As [lists], with the first token read already. */
    inline fun restOfLists(read: (Word) -> Unit) {
        while (token != Token.CLOSE) {
            if (token != Token.OPEN) fail("a list is needed here")
            next()
            read(word ?: fail("an unknown list"))
            next()
        }
    }

    /** Whether the word last read by [parts] is the first of a list, and does not stand alone. */
    var isList: Boolean = false
        private set

    /** Reads the first word of the next list, or a word that stands alone; false at the end of the list the reader is in. */
    fun nextPart(): Boolean {
        if (next() == Token.CLOSE) return false
        isList = token == Token.OPEN
        if (isList) next()
        return true
    }

    /** As [lists], where words can stand between the lists. */
    inline fun parts(read: (Word) -> Unit) {
        while (nextPart()) read(word ?: unexpected())
    }

    fun unexpected(): Nothing = fail("${currentText()} has no place here")

    /** How many lists the reader is in. */
    val depth: Int get() = syntax.depth

    /** Passes over the rest of the lists deeper than [depth], as after an error in one of them. */
    fun leave(depth: Int) {
        while (syntax.depth > depth) if (next() == Token.END) fail("the file ends in the middle of a list")
    }

    /** Passes over the list the reader is in. */
    fun skip(): Unit = syntax.skipList()

    /** The current token as a text, whether it is quoted or not. */
    fun currentText(): String = syntax.text()

    /** The current token as a text a name can be: not a number that is not quoted. */
    fun currentName(): String {
        if (token != Token.WORD && token != Token.STRING) fail("a text is needed here")
        return syntax.text()
    }

    /** Reads a text. */
    fun text(): String {
        next()
        return currentName()
    }

    /** Reads a text or a number, as it is written. */
    fun anyText(): String {
        next()
        if (token == Token.OPEN || token == Token.CLOSE || token == Token.END) fail("a text is needed here")
        return syntax.text()
    }

    /** Reads the text that is the rest of a list. */
    fun onlyText(): String = text().also { close() }

    fun flag(): Boolean {
        next()
        return when (word) {
            Word.YES -> true
            Word.NO -> false
            else -> fail("yes or no is needed here")
        }
    }

    fun onlyFlag(): Boolean = flag().also { close() }

    /** Reads what follows a word that alone means yes. */
    fun flagOrBare(): Boolean {
        if (next() == Token.CLOSE) return true
        val value = word == Word.YES
        if (!value && word != Word.NO) fail("yes or no is needed here")
        close()
        return value
    }

    /** Reads what follows a word of [parts]: a flag, or nothing, which means [usual]. */
    fun flagOr(usual: Boolean): Boolean {
        if (!isList || next() == Token.CLOSE) return usual
        val value = when (word) {
            Word.YES, Word.TRUE -> true
            Word.NO, Word.FALSE -> false
            else -> fail("yes or no is needed here")
        }
        close()
        return value
    }

    /** Reads a flag, null where the file says that something else decides. */
    fun optionalFlag(): Boolean? {
        next()
        return when (word) {
            Word.YES -> true
            Word.NO -> false
            Word.NONE -> null
            else -> fail("yes, no or none is needed here")
        }
    }

    fun double(): Double {
        next()
        return currentDouble()
    }

    fun currentDouble(): Double = syntax.double()

    fun onlyDouble(): Double = double().also { close() }

    fun int(): Int {
        next()
        return currentInt()
    }

    fun currentInt(): Int {
        if (token != Token.NUMBER) fail("a whole number is needed here")
        return syntax.int()
    }

    fun onlyInt(): Int = int().also { close() }

    /** Reads a length. */
    fun length(): Int {
        next()
        return currentLength()
    }

    fun currentLength(): Int = syntax.units(places, longest)

    fun onlyLength(): Int = length().also { close() }

    fun point(): Point = Point(length(), length())

    fun onlyPoint(): Point = point().also { close() }

    fun angle(): Angle = Angle(double())

    fun onlyAngle(): Angle = angle().also { close() }

    fun onlyColor(): Color = Color.ofBytes(int(), int(), int(), double().coerceIn(0.0, 1.0)).also { close() }

    /** Reads an id that is the rest of a list. One the file used before is taken as the next that is free. */
    fun onlyId(): Uuid {
        var id = Uuid.parse(text()) ?: Uuid.random()
        while (!used.add(id)) id = id.next()
        close()
        return id
    }

    /** Reads an id that others can have too. */
    fun anyId(): Uuid = anyText().let { Uuid.parse(it) ?: Uuid.random() }

    /** Reads the content of a file, written in base 64, to the end of the list. */
    fun onlyBase64(): ByteArray = readBase64(Token.CLOSE)

    /** Reads the content of a file, written in base 64 between bars. */
    fun barredBase64(): ByteArray = readBase64(Token.BAR)

    private fun readBase64(last: Token): ByteArray {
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
