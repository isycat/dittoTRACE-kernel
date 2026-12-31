package dittotrace.yaml

import dittotrace.syntax.ByteSink

/** What YAML takes for true, false or nothing in one of its versions. */
private val WORDS = setOf("true", "false", "yes", "no", "on", "off", "y", "n", "null", "~", "=", "<<", ".nan", ".inf", "-.inf", "+.inf")

private const val FIRST_PRINTED = ' '
private const val DELETE = '\u007F'
private const val LAST_CONTROL = '\u009F'
private const val HEX = 16
private const val CODE_DIGITS = 4

/** Marks that stand for something of YAML's own at the start of a text. */
private const val MARKS = "&*!|>'\"%@`{}[],#"

/** Starts of a text that YAML could take for a number, a time or a date. */
private const val NUMBER_STARTS = "0123456789+-."
private const val NUMBER_MARKS = "0123456789abcdefxoABCDEFXO+-._:TtZz "

/** Whether [c] can not stand in a file as it is: a control, one half of a pair, a line end or a mark of the byte order. */
internal fun isUnprinted(c: Char): Boolean =
    c < FIRST_PRINTED || c in DELETE..LAST_CONTROL || c == '\u2028' || c == '\u2029' || c == '\uFEFF' || c == '\uFFFE' || c == '\uFFFF'

/** Whether [text] can stand after a key without quotes and is read as the same text, whatever kind of thing it is taken for. */
internal fun isPlain(text: String): Boolean = when {
    text.isEmpty() || text[0] == ' ' || text.last() == ' ' || text.last() == ':' -> false
    text[0] in MARKS -> false
    (text[0] == '-' || text[0] == '?' || text[0] == ':') && (text.length == 1 || text[1] == ' ') -> false
    text == "---" || text == "..." || text.startsWith("--- ") || text.startsWith("... ") -> false
    text.contains(": ") || text.contains(" #") -> false
    else -> text.none(::isUnprinted) && !hasLoneHalf(text)
}

/** Whether YAML could take the [text] for a number, a date, true, false or nothing. */
internal fun looksTyped(text: String): Boolean =
    text.lowercase() in WORDS || (text[0] in NUMBER_STARTS && text.any { it in '0'..'9' } && text.all { it in NUMBER_MARKS })

/** Whether YAML gives back the exact [text] of a key without quotes: it is no number, or a whole one in its plain form. */
internal fun isPlainKey(text: String): Boolean =
    isPlain(text) && (!looksTyped(text) || (text[0] in '1'..'9' && text.all { it in '0'..'9' }) || text == "0")

private fun hasLoneHalf(text: String): Boolean {
    var i = 0
    while (i < text.length) {
        if (text[i].isLowSurrogate()) return true
        if (text[i].isHighSurrogate()) {
            if (i + 1 == text.length || !text[i + 1].isLowSurrogate()) return true
            i++
        }
        i++
    }
    return false
}

internal fun ByteSink.text(text: String) = bytes(text.encodeToByteArray())

/** Appends [text] between quotes, those of the kind that needs no escapes where that is enough. */
internal fun ByteSink.quoted(text: String) {
    if (text.any(::isUnprinted) || hasLoneHalf(text)) return escaped(text)
    byte('\''.code)
    text(if ('\'' in text) text.replace("'", "''") else text)
    byte('\''.code)
}

private fun ByteSink.escaped(text: String) {
    byte('"'.code)
    text(
        buildString {
            for ((i, c) in text.withIndex()) {
                when {
                    c == '"' || c == '\\' -> append('\\').append(c)
                    c == '\n' -> append("\\n")
                    c == '\t' -> append("\\t")
                    c == '\r' -> append("\\r")
                    isUnprinted(c) || isLoneHalf(text, i) -> append("\\u").append(c.code.toString(HEX).padStart(CODE_DIGITS, '0'))
                    else -> append(c)
                }
            }
        },
    )
    byte('"'.code)
}

private fun isLoneHalf(text: String, i: Int): Boolean = when {
    text[i].isHighSurrogate() -> text.getOrNull(i + 1)?.isLowSurrogate() != true
    text[i].isLowSurrogate() -> text.getOrNull(i - 1)?.isHighSurrogate() != true
    else -> false
}

/** The text that [bytes] hold between the quotes at [start] and just before [end]. */
internal fun unquoted(bytes: ByteArray, start: Int, end: Int, line: Int): String {
    val text = bytes.decodeToString(start + 1, end - 1)
    return if (bytes[start].toInt() == '\''.code) {
        if ('\'' in text) text.replace("''", "'") else text
    } else {
        if ('\\' in text) unescaped(text, line) else text
    }
}

private fun unescaped(text: String, line: Int) = buildString {
    var i = 0
    while (i < text.length) {
        val c = text[i++]
        if (c != '\\') {
            append(c)
            continue
        }
        val kind = text[i++]
        val digits = CODES[kind]
        if (digits == null) {
            append(ESCAPES[kind] ?: throw YamlError("Unknown escape \\$kind", line))
            continue
        }
        val code =
            text.drop(i).take(digits).takeIf { it.length == digits }?.toIntOrNull(HEX) ?: throw YamlError("Bad code after \\$kind", line)
        i += digits
        appendCode(code)
    }
}

private fun StringBuilder.appendCode(code: Int) {
    if (code < FIRST_PAIRED) {
        append(code.toChar())
    } else {
        append((HIGH_HALF + ((code - FIRST_PAIRED) shr HALF_BITS)).toChar())
        append((LOW_HALF + (code and HALF_MASK)).toChar())
    }
}

private const val FIRST_PAIRED = 0x10000
private const val HIGH_HALF = 0xD800
private const val LOW_HALF = 0xDC00
private const val HALF_BITS = 10
private const val HALF_MASK = 0x3FF

/** How many digits the code of a character has after each letter that stands for one. */
private val CODES = mapOf('x' to 2, 'u' to CODE_DIGITS, 'U' to 2 * CODE_DIGITS)
private val ESCAPES = mapOf(
    '0' to '\u0000',
    'a' to '\u0007',
    'b' to '\b',
    't' to '\t',
    'n' to '\n',
    'v' to '\u000B',
    'f' to '\u000C',
    'r' to '\r',
    'e' to '\u001B',
    ' ' to ' ',
    '"' to '"',
    '/' to '/',
    '\\' to '\\',
    'N' to '\u0085',
    '_' to '\u00A0',
    'L' to '\u2028',
    'P' to '\u2029',
)
