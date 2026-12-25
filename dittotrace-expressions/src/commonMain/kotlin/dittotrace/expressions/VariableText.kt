package dittotrace.expressions

/** Gives the text a `${name}` stands for, or null where nothing has that name. */
fun interface VariableSource {
    fun textOf(name: String): String?
}

enum class TextUse {
    /** Shown to a person. */
    SHOWN,

    /** Read by the rule checks, the only ones that see `${ERC_ERROR …}` and its kin. */
    CHECKED,

    /** An address of a file or a page, in which a backslash is not an escape. */
    ADDRESS,
}

/**
 * Texts with `${variables}` and `@{expressions}`. A backslash before either keeps it as it is written: while the text is worked
 * on, [KEPT_VARIABLE] and [KEPT_EXPRESSION] stand for such an escaped beginning, and [withoutMarks] takes them out again.
 */
class VariableText(private val evaluator: Evaluator, private val source: VariableSource) {
    /** The [text] with variables filled in, and those in their values, and expressions worked out. */
    fun resolved(text: String, use: TextUse = TextUse.SHOWN): String {
        var result = text
        repeat(MOST_PASSES) {
            if (!hasVariables(result)) return result
            result = expanded(result, use)
            if ("@{" in result) result = evaluator.evaluate(result).text
        }
        return result
    }

    /** The [text] with each variable filled in once. Expressions keep their place, with their variables filled in. */
    fun expanded(text: String, use: TextUse = TextUse.SHOWN): String = if (hasVariables(text)) expanded(text, use, 0) else text

    private fun expanded(text: String, use: TextUse, depth: Int): String {
        val result = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val next = when {
                c == KEPT_VARIABLE || c == KEPT_EXPRESSION -> copyKept(text, i, i + 1, c, result)
                c == '\\' && use != TextUse.ADDRESS && isBeginning(text, i + 1) ->
                    copyKept(text, i, i + 3, if (text[i + 1] == '$') KEPT_VARIABLE else KEPT_EXPRESSION, result)
                isBeginning(text, i) -> {
                    val inside = StringBuilder()
                    val end = readInside(text, i + 2, c == '@', inside)
                    if (inside.isNotEmpty()) result.appendExpanded(inside.toString(), c == '@', use, depth)
                    end
                }
                else -> {
                    result.append(c)
                    i + 1
                }
            }
            i = next
        }
        return result.toString()
    }

    private fun StringBuilder.appendExpanded(inside: String, isExpression: Boolean, use: TextUse, depth: Int) {
        var token = if (hasVariables(inside) && depth < MOST_PASSES) expanded(inside, use, depth + 1) else inside
        if (isExpression) {
            append("@{").append(token).append('}')
            return
        }
        if ("@{" in token) token = evaluator.evaluate(token).text
        if (use != TextUse.CHECKED && CHECK_MARKS.any { token.startsWith(it) }) return
        append(source.textOf(token) ?: "\${$token}")
    }

    /** Appends what is in the braces opened before [from], and returns the place after them. */
    private fun readInside(text: String, from: Int, isExpression: Boolean, target: StringBuilder): Int {
        var depth = 1
        var i = from
        while (i < text.length) {
            val c = text[i]
            if (c == KEPT_VARIABLE || c == KEPT_EXPRESSION) {
                i = copyKept(text, i, i + 1, c, target)
                continue
            }
            val quoted = if (isExpression) quotedLength(text, i) else 0
            if (quoted > 0) {
                target.append(text, i, i + quoted)
                i += quoted
                continue
            }
            if (c == '{') depth++
            if (c == '}' && --depth == 0) return i + 1
            target.append(c)
            i++
        }
        return i
    }

    /** Copies an escaped variable whose content starts at [from], through its closing brace. */
    private fun copyKept(text: String, at: Int, from: Int, mark: Char, target: StringBuilder): Int {
        var depth = 1
        var end = maxOf(at, from)
        while (end < text.length && depth > 0) {
            if (text[end] == '{') depth++
            if (text[end] == '}') depth--
            end++
        }
        target.append(mark).append(text, from, end)
        return end
    }

    companion object {
        /** Code points no text can hold. */
        const val KEPT_VARIABLE: Char = '\uFDD0'
        const val KEPT_EXPRESSION: Char = '\uFDD1'
        private const val MOST_PASSES = 6
        private val CHECK_MARKS = listOf("ERC_WARNING", "ERC_ERROR", "DRC_WARNING", "DRC_ERROR")
        private val GENERATED = Regex("\\$\\{[\\w.]+(\\([^(){}]+\\))?\\}|@\\{.*\\}")

        fun hasVariables(text: String): Boolean = "\${" in text || "@{" in text

        /** Whether a field with this [name] gets its value from what it names, as `${NET_NAME(1)}` does. */
        fun isGeneratedField(name: String): Boolean = GENERATED.matches(name)

        /** The [text] with escaped variables as they are read, or with their backslash again. */
        fun withoutMarks(text: String, withBackslash: Boolean = false): String {
            if (KEPT_VARIABLE !in text && KEPT_EXPRESSION !in text) return text
            val escape = if (withBackslash) "\\" else ""
            return text.replace("$KEPT_VARIABLE", "$escape\${").replace("$KEPT_EXPRESSION", "$escape@{")
        }

        /** The [path] with a slash for each backslash that stands before a variable, where it would be an escape. */
        fun pathWithVariables(path: String): String = path.replace("\\\${", "/\${").replace("\\@{", "/@{")

        private fun isBeginning(text: String, i: Int): Boolean =
            i + 1 < text.length && (text[i] == '$' || text[i] == '@') && text[i + 1] == '{'
    }
}

/** The length of the quoted text at [at] in an expression, or 0. After a number a quote is the sign for inches. */
private fun quotedLength(text: String, at: Int): Int {
    val quote = text[at]
    if (!quote.isQuote() || isAfterNumber(text, at)) return 0
    var i = at + 1
    while (i < text.length && text[i] != '\n') {
        if (text[i] == quote) return i - at + 1
        i += if (text[i] == '\\') 2 else 1
    }
    return 0
}

private fun isAfterNumber(text: String, at: Int): Boolean {
    var before = at - 1
    while (before >= 0 && (text[before].isLetter() || text[before].isQuote())) before--
    return before >= 0 && (text[before] in '0'..'9' || text[before] == '.')
}
