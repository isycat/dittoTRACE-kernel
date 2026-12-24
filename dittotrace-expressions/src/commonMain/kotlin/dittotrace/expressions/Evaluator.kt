package dittotrace.expressions

/** What became of a text: a part in [errors] is left as it was. */
data class Evaluation(val text: String, val errors: List<String>)

/** Works out the `@{expressions}` in texts, and fills in the `${variables}` it knows. Lengths are given in [unit]. */
class Evaluator(
    surroundings: Surroundings,
    private val unit: MeasureUnit = MeasureUnit.MILLIMETER,
    private val variables: (String) -> Value? = { null },
) {
    private val functions = Functions(surroundings)

    fun evaluate(text: String): Evaluation {
        if ("@{" !in text && "\${" !in text) return Evaluation(text, emptyList())
        val errors = mutableListOf<String>()
        val result = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val isExpression = text.startsWith("@{", i)
            if (!isExpression && !text.startsWith("\${", i)) {
                result.append(text[i++])
                continue
            }
            val end = if (isExpression) closingBrace(text, i + 2) else text.indexOf('}', i)
            if (end < 0) {
                errors += "No closing brace: ${text.substring(i)}"
                result.append(text, i, i + 2)
                i += 2
                continue
            }
            val inside = text.substring(i + 2, end)
            val value = if (isExpression) calculated(inside, errors) else known(inside, errors)
            result.append(value ?: text.substring(i, end + 1))
            i = end + 1
        }
        return Evaluation(result.toString(), errors)
    }

    private fun known(name: String, errors: MutableList<String>): String? =
        variables(name)?.toString().also { if (it == null) errors += "Undefined variable: $name" }

    private fun calculated(expression: String, errors: MutableList<String>): String? = try {
        Calculation(withMeasures(expression), unit, functions, variables).value().toString()
    } catch (error: EvaluationError) {
        errors += "Failed to evaluate expression: @{$expression}: ${error.message}"
        null
    }

    /** The [expression] with the value of each variable that a unit follows, as in `${width}mm`. */
    private fun withMeasures(expression: String): String {
        var result = expression
        var i = result.indexOf("\${")
        while (i >= 0) {
            val end = result.indexOf('}', i)
            if (end < 0) break
            val value = if (MeasureUnit.startsWithSymbol(result, end + 1)) variables(result.substring(i + 2, end))?.toString() else null
            if (value != null) result = result.replaceRange(i, end + 1, value)
            i = result.indexOf("\${", if (value != null) i + value.length else i + 2)
        }
        return result
    }
}

/** The brace that closes what is open at [from], or -1. */
private fun closingBrace(text: String, from: Int): Int {
    var depth = 1
    for (i in from until text.length) {
        if (text[i] == '{') depth++
        if (text[i] == '}' && --depth == 0) return i
    }
    return -1
}
