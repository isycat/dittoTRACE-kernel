package dittotrace.expressions

import dittotrace.syntax.parseDouble
import kotlin.math.pow

/**
 * Reads the inside of an `@{expression}` and works it out on the way. A wrong expression throws an [EvaluationError]. Variables can
 * stand without `${}` where [hasPlainNames].
 */
internal class Calculation(
    private val text: String,
    private val unit: MeasureUnit,
    private val functions: Functions,
    private val variables: (String) -> Value?,
    private val hasPlainNames: Boolean = false,
) {
    private var at = 0

    fun value(): Value {
        val value = comparison()
        if (peek() != END) fail()
        return value
    }

    private fun comparison(): Value {
        var left = sum()
        while (true) {
            val sign = COMPARISONS.find { isNext(it) } ?: return left
            at += sign.length
            left = compared(left, sum(), sign)
        }
    }

    private fun compared(left: Value, right: Value, sign: String): Value {
        val areTexts = left is Value.Text && right is Value.Text && sign in EQUALITIES
        val a = if (areTexts) 0.0 else left.number
        val b = if (areTexts) (if (left == right) 0.0 else 1.0) else right.number
        val result = when (sign) {
            "<=" -> a <= b
            ">=" -> a >= b
            "==" -> a == b
            "!=" -> a != b
            "<" -> a < b
            else -> a > b
        }
        return Value.Number(if (result) 1.0 else 0.0)
    }

    private fun sum(): Value {
        var left = product()
        while (true) {
            left = when {
                take('+') -> {
                    val right = product()
                    val isText = left is Value.Text || right is Value.Text
                    if (isText) Value.Text("$left$right") else Value.Number(left.number + right.number)
                }
                take('-') -> Value.Number(left.number - product().number)
                else -> return left
            }
        }
    }

    private fun product(): Value {
        var left = signed()
        while (true) {
            left = when {
                take('*') -> Value.Number(left.number * signed().number)
                take('/') -> Value.Number(left.number / divisor(signed(), "Division"))
                take('%') -> Value.Number(left.number.rem(divisor(signed(), "Modulo")))
                else -> return left
            }
        }
    }

    private fun divisor(value: Value, use: String): Double = value.number.also { if (it == 0.0) throw EvaluationError("$use by zero") }

    private fun signed(): Value = when {
        take('-') -> Value.Number(0.0 - signed().number)
        take('+') -> signed()
        else -> {
            val base = operand()
            if (take('^')) Value.Number(base.number.pow(signed().number)) else base
        }
    }

    private fun operand(): Value {
        val next = peek()
        return when {
            take('(') -> comparison().also { if (!take(')')) fail() }
            next == '"' || next == '\'' -> Value.Text(quoted())
            next.isDigit() || (next == '.' && at + 1 < text.length && text[at + 1].isDigit()) -> Value.Number(number())
            isNext("\${") -> {
                at += 2
                val name = name()
                if (!take('}')) fail()
                variable(name)
            }
            else -> {
                val name = name()
                val isCall = take('(')
                if (!isCall && !hasPlainNames) fail()
                if (isCall) functions.call(name, arguments()) else variable(name)
            }
        }
    }

    private fun variable(name: String): Value = variables(name) ?: throw EvaluationError("Undefined variable: $name")

    private fun arguments(): List<Value> {
        if (take(')')) return emptyList()
        val arguments = mutableListOf(comparison())
        while (take(',')) arguments += comparison()
        if (!take(')')) fail()
        return arguments
    }

    private fun name(): String {
        peek()
        val start = at
        while (at < text.length && (if (at == start) text[at].isLetterOfName() else text[at].isPartOfName())) at++
        if (at == start) fail()
        return text.substring(start, at)
    }

    private fun quoted(): String {
        val quote = text[at++]
        return buildString {
            while (at < text.length && text[at] != quote && text[at] != '\n') {
                val c = text[at++]
                if (c == '\\' && at < text.length) appendEscape(text[at++]) else append(c)
            }
            if (at >= text.length || text[at] != quote) throw EvaluationError("Missing closing quote in string literal")
            at++
        }
    }

    private fun StringBuilder.appendEscape(letter: Char) {
        when (letter) {
            'n' -> append('\n')
            't' -> append('\t')
            'r' -> append('\r')
            '\\', '"', '\'' -> append(letter)
            '0' -> append('\u0000')
            'x' -> {
                val start = at
                while (at < text.length && at < start + 2 && text[at].digitToIntOrNull(HEX) != null) at++
                if (at > start) append(text.substring(start, at).toInt(HEX).toChar()) else append("\\x")
            }
            else -> append('\\').append(letter)
        }
    }

    /** A number, with a scale such as k or a unit after it. A scale can stand where the point does, as in 3k3. */
    private fun number(): Double {
        val start = at
        skipDigits()
        var digits = text.substring(start, at)
        var scale: Double? = null
        if (at < text.length && text[at] == '.') {
            at++
            digits += '.'
        } else if (!isExponent()) {
            scale = scale()
            if (scale != null && at < text.length && text[at].isDigit()) digits += '.'
        }
        val fraction = at
        skipDigits()
        if (isExponent()) {
            at += 2
            skipDigits()
        }
        digits += text.substring(fraction, at)
        if (scale == null) scale = scale()
        val value = checkNotNull(parseDouble(digits)) * (scale ?: 1.0)
        if (!value.isFinite()) throw EvaluationError("Number out of range")
        return value * unitFactor()
    }

    private fun skipDigits() {
        while (at < text.length && text[at].isDigit()) at++
    }

    private fun isExponent(): Boolean {
        if (at >= text.length || (text[at] != 'e' && text[at] != 'E')) return false
        val digit = if (at + 1 < text.length && text[at + 1] in "+-") at + 2 else at + 1
        return digit < text.length && text[digit].isDigit()
    }

    /** The scale at this place, unless the letters there are a unit. */
    private fun scale(): Double? {
        val letter = text.getOrNull(at)?.takeIf { it.isLetterOfName() } ?: return null
        val scale = scaleOf(letter) ?: return null
        val isPoint = letter == 'R' || letter == 'F'
        val isBeforeLetter = at + 1 < text.length && text[at + 1].isLetterOfName()
        if (MeasureUnit.ofSymbol(text.substring(at, unitEnd(at))) != null || (isPoint && isBeforeLetter)) return null
        at++
        return scale
    }

    private fun unitFactor(): Double {
        var start = at
        while (start < text.length && text[start].isSpace()) start++
        val end = unitEnd(start)
        val found = MeasureUnit.ofSymbol(text.substring(start, end)) ?: return 1.0
        at = end
        return unit.per(found)
    }

    private fun unitEnd(from: Int): Int {
        var end = from
        while (end < text.length && text[end].isPartOfUnit()) end++
        return end
    }

    private fun isNext(sign: String): Boolean {
        peek()
        return text.startsWith(sign, at)
    }

    private fun take(sign: Char): Boolean = (peek() == sign).also { if (it) at++ }

    private fun peek(): Char {
        while (at < text.length && text[at].isSpace()) at++
        return if (at < text.length) text[at] else END
    }

    private fun fail(): Nothing = throw EvaluationError("Syntax error in calculation expression")

    private fun Char.isDigit() = this in '0'..'9'

    private fun Char.isSpace() = this in " \t\r\n\u000C\u000B\u00A0\u2028\u2029\u202F\u205F\u3000" || this in '\u2000'..'\u200A'

    private fun Char.isLetter() = this in 'a'..'z' || this in 'A'..'Z' || (this >= '\u0080' && this != '\uFFFD' && !isSpace())

    private fun Char.isLetterOfName() = this == '_' || isLetter()

    private fun Char.isPartOfName() = isLetterOfName() || isDigit()

    private fun Char.isPartOfUnit() = isLetter() || isQuote()

    private companion object {
        const val END = '\u0000'
        const val HEX = 16
        val COMPARISONS = listOf("<=", ">=", "==", "!=", "<", ">")
        val EQUALITIES = listOf("==", "!=")
    }
}

/** Quotes stand for inches and feet. */
internal fun Char.isQuote(): Boolean = this == '"' || this == '\''
