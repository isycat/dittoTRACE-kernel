package dittotrace.yaml

import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.syntax.NumberScanner

/** Reads one line word by word, as a [LineWriter] wrote it. */
class LineReader internal constructor(
    private val lines: YamlLines,
    private val bytes: ByteArray,
    private var at: Int,
    private val end: Int,
    private val places: Int,
    /** The line of the file, counted from one. */
    val number: Int,
) {
    private val scanner = NumberScanner()

    init {
        at = lines.skipSpaces(at, end)
    }

    val isAtEnd: Boolean get() = at >= end

    fun fail(reason: String): Nothing = throw YamlError(reason, number)

    /** Whether the next word starts like a number. */
    val isAtNumber: Boolean get() {
        if (isAtEnd) return false
        val c = bytes[at].toInt().toChar()
        return c in '0'..'9' ||
            ((c == '-' || c == '.') && at + 1 < end && bytes[at + 1].toInt().toChar().let { it in '0'..'9' || it == '.' })
    }

    private fun wordEnd(): Int {
        if (isAtEnd) fail("The line ends too early")
        var past = at
        while (past < end && bytes[past].toInt() != YamlLines.SPACE) past++
        return past
    }

    private fun moveTo(past: Int) {
        if (past < end && bytes[past].toInt() != YamlLines.SPACE) fail("A word goes on where it should end")
        at = lines.skipSpaces(past, end)
    }

    fun word(): String {
        val past = wordEnd()
        return lines.words[at, past].also { moveTo(past) }
    }

    /** Whether the next word is [word]. */
    fun startsWith(word: String): Boolean {
        val past = at + word.length
        if (past > end || !word.indices.all { bytes[at + it].toInt() == word[it].code }) return false
        return past == end || bytes[past].toInt() == YamlLines.SPACE
    }

    /** Goes past the next word if it is [word], and says whether it is. */
    fun skip(word: String): Boolean = startsWith(word).also { if (it) moveTo(at + word.length) }

    /** Goes past [mark] if the next word starts with it, and says whether it does. */
    fun skipMark(mark: Char): Boolean = (!isAtEnd && bytes[at].toInt() == mark.code).also { if (it) at++ }

    private fun scan(from: Int): Int {
        if (!scanner.scan(bytes, from, end)) fail("There should be a number")
        return scanner.end
    }

    fun length(): Int {
        val past = scan(at)
        return scanner.toUnits(places, Int.MAX_VALUE).also { moveTo(past) }
    }

    fun number(): Double {
        val past = scan(at)
        return scanner.toDouble().also { moveTo(past) }
    }

    fun whole(): Long {
        var past = at
        while (past < end && bytes[past].toInt() != YamlLines.SPACE) past++
        return (bytes.decodeToString(at, past).toLongOrNull() ?: fail("There should be a whole number")).also { moveTo(past) }
    }

    fun angle(): Angle = Angle(number())

    fun point(): Point {
        val comma = scan(at)
        val x = scanner.toUnits(places, Int.MAX_VALUE)
        if (comma >= end || bytes[comma].toInt() != ','.code) fail("There should be a place, as 10,20")
        val past = scan(comma + 1)
        return Point(x, scanner.toUnits(places, Int.MAX_VALUE)).also { moveTo(past) }
    }

    /** Stops where the line has more words. */
    fun finish() {
        if (!isAtEnd) fail("'${word()}' is not understood here")
    }
}

fun LineReader.id(): Uuid {
    val text = word()
    return Uuid.parse(text) ?: fail("'$text' is no id")
}
