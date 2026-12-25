package dittotrace.files

import dittotrace.drawing.Color
import dittotrace.geometry.Angle
import dittotrace.syntax.Token

/** Reads the text that is the rest of a list. */
fun KicadReader.onlyText(): String = text().also { close() }

fun KicadReader.flag(): Boolean {
    next()
    return when (word) {
        Word.YES -> true
        Word.NO -> false
        else -> fail("yes or no is needed here")
    }
}

fun KicadReader.onlyFlag(): Boolean = flag().also { close() }

/** Reads what follows a word that alone means yes. */
fun KicadReader.flagOrBare(): Boolean {
    if (next() == Token.CLOSE) return true
    val value = word == Word.YES
    if (!value && word != Word.NO) fail("yes or no is needed here")
    close()
    return value
}

/** Reads what follows a word of [parts]: a flag, or nothing, which means [usual]. */
fun KicadReader.flagOr(usual: Boolean): Boolean {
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
fun KicadReader.optionalFlag(): Boolean? {
    next()
    return when (word) {
        Word.YES -> true
        Word.NO -> false
        Word.NONE -> null
        else -> fail("yes, no or none is needed here")
    }
}

fun KicadReader.double(): Double {
    next()
    return currentDouble()
}

fun KicadReader.onlyDouble(): Double = double().also { close() }

fun KicadReader.int(): Int {
    next()
    return currentInt()
}

fun KicadReader.onlyInt(): Int = int().also { close() }

/** Reads a length. */
fun KicadReader.length(): Int {
    next()
    return currentLength()
}

fun KicadReader.onlyLength(): Int = length().also { close() }

fun KicadReader.angle(): Angle = Angle(double())

fun KicadReader.onlyAngle(): Angle = angle().also { close() }

fun KicadReader.onlyColor(): Color = Color.ofBytes(int(), int(), int(), double().coerceIn(0.0, 1.0)).also { close() }
