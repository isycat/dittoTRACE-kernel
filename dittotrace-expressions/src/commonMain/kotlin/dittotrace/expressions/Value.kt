package dittotrace.expressions

import dittotrace.syntax.formatPlaces
import dittotrace.syntax.parseDouble
import kotlin.math.abs
import kotlin.math.floor

/** A number or a text. */
sealed interface Value {
    data class Number(val value: Double) : Value {
        /** Whole numbers have no point, even where they are a rounding error off. */
        override fun toString(): String {
            val whole = roundedAwayFromZero(value)
            return if (abs(value - whole) < WHOLE_TOLERANCE && abs(whole) < LARGEST_WHOLE) formatPlaces(whole, 0) else shortest(value)
        }
    }

    data class Text(val value: String) : Value {
        override fun toString(): String = value
    }

    val number: Double get() = when (this) {
        is Number -> value
        is Text -> parseWhole(value) ?: throw EvaluationError("Cannot convert '$value' to number")
    }
}

/** The reason an expression has no value. */
internal class EvaluationError(message: String) : Exception(message)

/** The number a [text] spells from its first to its last character. */
internal fun parseWhole(text: String): Double? {
    val isNumber = NUMBER.matches(text)
    return if (isNumber) parseDouble(text) else null
}

internal fun roundedAwayFromZero(value: Double): Double {
    val whole = floor(abs(value))
    val size = if (abs(value) - whole >= 0.5) whole + 1 else whole
    return if (value < 0 || 1 / value < 0) -size else size
}

/** The fewest digits that read back as [value], with a power of ten for the very small and the very large. */
internal fun shortest(value: Double): String {
    if (value.isNaN()) return "nan"
    if (value.isInfinite()) return if (value > 0) "inf" else "-inf"
    val text = abs(value).toString().uppercase()
    val mantissa = text.substringBefore('E')
    val point = mantissa.indexOf('.').let { if (it < 0) mantissa.length else it } + (text.substringAfter('E', "0")).toInt()
    val all = mantissa.replace(".", "")
    val digits = all.trimStart('0')
    val power = point - (all.length - digits.length) - 1
    val shown = digits.trimEnd('0').ifEmpty { "0" }
    val sign = if (value < 0) "-" else ""
    return sign + when {
        digits.isEmpty() -> "0"
        power < SMALLEST_PLAIN_POWER || power >= FIRST_LONG_POWER -> {
            val rest = shown.drop(1).let { if (it.isEmpty()) "" else ".$it" }
            "${shown[0]}${rest}e${if (power < 0) '-' else '+'}${abs(power).toString().padStart(2, '0')}"
        }
        power < 0 -> "0." + "0".repeat(-power - 1) + shown
        shown.length <= power + 1 -> shown.padEnd(power + 1, '0')
        else -> shown.substring(0, power + 1) + "." + shown.substring(power + 1)
    }
}

private val NUMBER = Regex("-?(\\d+\\.?\\d*|\\.\\d+)([eE][+-]?\\d+)?")
private const val WHOLE_TOLERANCE = 1e-10
private const val LARGEST_WHOLE = 1e15
private const val SMALLEST_PLAIN_POWER = -4
private const val FIRST_LONG_POWER = 16

internal fun Value.numberOrNull(): Double? = when (this) {
    is Value.Number -> value
    is Value.Text -> parseWhole(value)
}
