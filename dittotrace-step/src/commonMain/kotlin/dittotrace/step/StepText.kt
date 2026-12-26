package dittotrace.step

import dittotrace.syntax.formatPlaces
import kotlin.math.abs

/** A length in millimetres, or any other number, as STEP files have it: with a point, and without zeros at the end. */
internal fun number(value: Double, places: Int = LENGTH_PLACES): String {
    val text = formatPlaces(if (abs(value) < SMALLEST) 0.0 else value, places).trimEnd('0')
    return if (text == "-0.") "0." else text
}

/** [text] in quotes, with all letters that are not plain ones by their numbers. */
internal fun quoted(text: String): String = buildString {
    append('\'')
    var isWide = false
    for (c in text) {
        val isPlain = c in ' '..'~'
        if (isPlain == isWide) {
            append(if (isWide) "\\X0\\" else "\\X2\\")
            isWide = !isWide
        }
        when {
            !isPlain -> append(c.code.toString(HEX).uppercase().padStart(HEX_DIGITS, '0'))
            c == '\'' || c == '\\' -> append(c).append(c)
            else -> append(c)
        }
    }
    if (isWide) append("\\X0\\")
    append('\'')
}

/** References to the entities with these [ids], in brackets. */
internal fun list(ids: List<Int>): String = ids.joinToString(",", "(", ")") { "#$it" }

private const val LENGTH_PLACES = 12
private const val SMALLEST = 1e-13
private const val HEX = 16
private const val HEX_DIGITS = 4
