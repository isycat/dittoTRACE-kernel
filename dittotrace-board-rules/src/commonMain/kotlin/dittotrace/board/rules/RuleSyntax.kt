package dittotrace.board.rules

import dittotrace.maths.roundedToLong
import dittotrace.syntax.parseDouble

/** What is wrong with a rule, [at] so many characters into its text. */
data class RuleFault(val message: String, val at: Int)

internal class RuleSyntaxError(val fault: RuleFault) : Exception(fault.message)

/** The tree of a condition as it is written. */
internal sealed interface Syntax {
    val at: Int

    data class Measure(override val at: Int, val value: Double, val text: String, val unit: RuleUnit?) : Syntax

    data class Quoted(override val at: Int, val text: String) : Syntax

    /** `A`, or with [path] something of it, such as `A.Parent.Reference`. */
    data class Name(override val at: Int, val path: List<Word>) : Syntax

    /** A function of what [of] names. */
    data class Call(override val at: Int, val of: Name, val function: Word, val arguments: List<Syntax>) : Syntax

    data class Not(override val at: Int, val of: Syntax) : Syntax

    data class Pair(override val at: Int, val sign: Sign, val left: Syntax, val right: Syntax) : Syntax

    data class Word(val at: Int, val text: String)

    enum class Sign(val text: String) {
        AND("&&"),
        OR("||"),
        EQUAL("=="),
        NOT_EQUAL("!="),
        AT_MOST("<="),
        AT_LEAST(">="),
        LESS("<"),
        MORE(">"),
        PLUS("+"),
        MINUS("-"),
        TIMES("*"),
        OVER("/"),
    }
}

/**
 * Reads a condition. As in KiCad, `&&` binds looser than `||`, `!` looser than sums, and comparisons do not chain.
 * [units] is false where measures have none.
 */
internal class RuleSyntaxReader(private val source: String, private val units: Boolean = true) {
    private var at = 0

    /** The tree, or null for a text with nothing in it. */
    fun read(): Syntax? {
        skipSpace()
        if (at == source.length) return null
        val tree = both()
        if (at < source.length) fail(unexpected())
        return tree
    }

    private fun both(): Syntax = pairs(::either, Syntax.Sign.AND)

    private fun either(): Syntax = pairs(::comparison, Syntax.Sign.OR)

    private fun comparison(): Syntax {
        val left = negated()
        val start = at
        val sign = COMPARISONS.find(::take) ?: return left
        return Syntax.Pair(start, sign, left, negated()).also { if (COMPARISONS.any { sign -> isNext(sign) }) fail(unexpected()) }
    }

    private fun negated(): Syntax {
        val start = at
        if (peek() != '!' || isNext(Syntax.Sign.NOT_EQUAL)) return sum()
        at++
        skipSpace()
        return Syntax.Not(start, negated())
    }

    private fun sum(): Syntax = pairs(::product, Syntax.Sign.PLUS, Syntax.Sign.MINUS)

    private fun product(): Syntax = pairs(::signed, Syntax.Sign.TIMES, Syntax.Sign.OVER)

    private fun pairs(part: () -> Syntax, vararg signs: Syntax.Sign): Syntax {
        var tree = part()
        while (true) {
            val start = at
            val sign = signs.find(::take) ?: return tree
            tree = Syntax.Pair(start, sign, tree, part())
        }
    }

    private fun signed(): Syntax {
        val start = at
        return when {
            take(Syntax.Sign.PLUS) -> signed()
            take(Syntax.Sign.MINUS) -> Syntax.Pair(start, Syntax.Sign.MINUS, Syntax.Measure(start, 0.0, "", null), signed())
            else -> operand()
        }
    }

    private fun operand(): Syntax {
        val c = peek()
        return when {
            c == '(' -> {
                at++
                skipSpace()
                both().also { expect(')') }
            }
            c == '\'' -> quoted()
            c.isDigit() -> measure()
            c.isLetter() -> name()
            else -> fail(unexpected())
        }
    }

    private fun quoted(): Syntax {
        val start = at++
        val text = StringBuilder()
        while (at < source.length && source[at] != '\'') {
            if (source[at] == '\\' && source.getOrNull(at + 1) == '\'') at++
            text.append(source[at++])
        }
        at = minOf(at + 1, source.length)
        skipSpace()
        return Syntax.Quoted(start, text.toString())
    }

    private fun measure(): Syntax {
        val start = at
        val digits = StringBuilder()
        var scale = 1.0
        var hasPoint = false
        while (at < source.length) {
            val c = source[at]
            val infix = if (source.getOrElse(at + 1) { ' ' }.isDigit()) INFIXES[c] else null
            when {
                c.isDigit() -> digits.append(c)
                hasPoint || (c != '.' && c != ',' && infix == null) -> break
                else -> {
                    hasPoint = true
                    digits.append('.')
                    scale = infix ?: 1.0
                }
            }
            at++
        }
        val value = checkNotNull(parseDouble(digits.toString().trimEnd('.'))) * scale
        val text = source.substring(start, at)
        skipSpace()
        val unitAt = at
        val unit = RuleUnit.entries.find {
            source.startsWith(it.symbol, at) &&
                !source.getOrElse(at + it.symbol.length) { ' ' }.isPartOfWord()
        }
        if (unit != null) {
            if (!units) throw RuleSyntaxError(RuleFault("Unexpected units for '$text'", unitAt))
            at += unit.symbol.length
            skipSpace()
        }
        return Syntax.Measure(start, scaled(value, unit), text, unit)
    }

    private fun scaled(value: Double, unit: RuleUnit?) = when (unit) {
        null, RuleUnit.DEGREE -> value
        else -> (value * unit.scale).roundedToLong().toDouble()
    }

    private fun name(): Syntax {
        val start = at
        val path = arrayListOf(word())
        while (peek() == '.') {
            at++
            skipSpace()
            if (!peek().isLetter()) fail(unexpected())
            val word = word()
            if (peek() != '(') {
                path += word
                continue
            }
            at++
            skipSpace()
            val call = Syntax.Call(start, Syntax.Name(start, path), word, arguments())
            if (peek() == '.') throw RuleSyntaxError(RuleFault("Unknown parent of property", start))
            return call
        }
        if (peek() == '(') throw RuleSyntaxError(RuleFault("Unknown parent of function parameters", start))
        return Syntax.Name(start, path)
    }

    private fun word(): Syntax.Word {
        val start = at
        while (at < source.length && source[at].isPartOfWord()) at++
        return Syntax.Word(start, source.substring(start, at)).also { skipSpace() }
    }

    private fun arguments(): List<Syntax> {
        val arguments = ArrayList<Syntax>()
        while (peek() != ')') {
            if (arguments.isNotEmpty()) expect(',')
            arguments += both()
        }
        expect(')')
        return arguments
    }

    private fun take(sign: Syntax.Sign): Boolean = isNext(sign).also {
        if (it) {
            at += sign.text.length
            skipSpace()
        }
    }

    private fun isNext(sign: Syntax.Sign): Boolean = source.startsWith(sign.text, at) &&
        (sign.text.length > 1 || source.getOrNull(at + 1) != '=' || sign.text !in "<>")

    private fun expect(c: Char) {
        if (peek() != c) fail(unexpected())
        at++
        skipSpace()
    }

    private fun peek(): Char = source.getOrElse(at) { END }

    private fun skipSpace() {
        while (at < source.length && source[at].isWhitespace()) at++
    }

    private fun unexpected(): String = when {
        at >= source.length -> "The expression is not complete"
        source.startsWith("\${", at) -> "Unresolved text variable reference"
        source[at].isPartOfWord() || source[at] in KNOWN -> "Unexpected '${source[at]}'"
        else -> "Unrecognized character '${source[at]}'"
    }

    private fun fail(message: String): Nothing = throw RuleSyntaxError(RuleFault(message, minOf(at, source.length)))

    private fun Char.isDigit() = this in '0'..'9'

    private fun Char.isLetter() = this == '_' || this in 'a'..'z' || this in 'A'..'Z'

    private fun Char.isPartOfWord() = isDigit() || isLetter()

    private companion object {
        const val END = '\u0000'
        const val KNOWN = "'()!=<>&|+-*/.,;"
        val COMPARISONS = listOf(
            Syntax.Sign.EQUAL,
            Syntax.Sign.NOT_EQUAL,
            Syntax.Sign.AT_MOST,
            Syntax.Sign.AT_LEAST,
            Syntax.Sign.LESS,
            Syntax.Sign.MORE,
        )
        val INFIXES = mapOf(
            'p' to 1e-12, 'n' to 1e-9, '\u00B5' to 1e-6, '\u03BC' to 1e-6, 'u' to 1e-6, 'm' to 1e-3, 'L' to 1e-3, 'R' to 1.0, 'F' to 1.0,
            'k' to 1e3, 'K' to 1e3, 'M' to 1e6, 'G' to 1e9, 'T' to 1e12,
        )
    }
}
