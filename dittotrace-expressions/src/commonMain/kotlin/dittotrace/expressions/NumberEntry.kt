package dittotrace.expressions

/** Reads what is typed where a number in [unit] is asked for, such as `2.5in + 10` or `x = 2; 3 * x`. */
class NumberEntry(
    surroundings: Surroundings,
    private val unit: MeasureUnit = MeasureUnit.MILLIMETER,
    private val variables: Map<String, Double> = emptyMap(),
) {
    private val functions = Functions(surroundings)

    /** What [text] comes to, 0 where it is empty and null where it is wrong. */
    fun read(text: String): Double? {
        if (text.isBlank()) return 0.0
        val known = HashMap(variables)
        val steps = text.split(';')
        for (step in steps.dropLast(1)) {
            val (name, value) = ASSIGNMENT.matchEntire(step)?.destructured ?: return null
            known[name] = calculated(value, known) ?: return null
        }
        return calculated(steps.last(), known)
    }

    private fun calculated(text: String, known: Map<String, Double>): Double? = try {
        val expression = if (CALL in text) text else text.replace(COMMA, ".")
        Calculation(expression, unit, functions, { name -> known[name]?.let(Value::Number) }, hasPlainNames = true).value().number
    } catch (_: EvaluationError) {
        null
    }

    private companion object {
        val ASSIGNMENT = Regex("""\s*([A-Za-z_]\w*)\s*=(?!=)(.*)""")
        val CALL = Regex("""[A-Za-z_]\w*\s*\(""")

        /** A comma that stands for the point of a number. */
        val COMMA = Regex(""",(?=\d)""")
    }
}
