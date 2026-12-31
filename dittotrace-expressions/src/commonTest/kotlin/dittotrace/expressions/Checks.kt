package dittotrace.expressions

import dittotrace.syntax.parseDouble
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A clock that stands still, and always the same random number. */
internal class FixedSurroundings(override val versionControl: VersionControl? = null) : Surroundings {
    override fun now(): Long = 1_728_000_000

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.25
}

/** Evaluates each line of [table], or two where the second starts with the arrow, up to `=>` (
 `~>` where the number is rounded,
 ⏎ for a new line,
 ⇥ for a tab,
) and compares it with what follows. */
internal fun check(
    table: String,
    vararg variables: Pair<String, Value>,
    unit: MeasureUnit = MeasureUnit.MILLIMETER,
    surroundings: Surroundings = FixedSurroundings(),
) {
    val evaluator = Evaluator(surroundings, unit, variables.toMap()::get)
    for (row in table.trimIndent().trim().replace(Regex("\\n +=> "), " => ").lines()) {
        val line = row.replace('⏎', '\n').replace('⇥', '\t')
        val arrow = if (" ~> " in line) " ~> " else " => "
        val text = line.substringBefore(arrow)
        val expected = line.substringAfter(arrow)
        val result = evaluator.evaluate(text)
        if (expected == "error") {
            assertTrue(result.errors.isNotEmpty(), "No error for $text, but ${result.text}")
            assertEquals(text, result.text)
            continue
        }
        assertEquals(emptyList(), result.errors, text)
        if (arrow == " ~> ") assertClose(expected, result.text, text) else assertEquals(expected, result.text, text)
    }
}

private fun assertClose(expected: String, actual: String, text: String) {
    val wanted = numberIn(expected)
    assertTrue(abs(numberIn(actual) - wanted) <= abs(wanted) * 0.001, "$text gives $actual, not $expected")
}

private fun numberIn(text: String): Double = parseDouble(Regex("[-\\d.]+(e[+-]?\\d+)?").find(text)!!.value)!!
