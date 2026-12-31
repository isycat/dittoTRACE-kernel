package dittotrace.model

import dittotrace.syntax.parseDouble

/** The letters that scale a value or stand in for its decimal point, as in 4K7. */
private val INFIX_SCALES = mapOf(
    'p' to 1e-12, 'n' to 1e-9, 'µ' to 1e-6, 'μ' to 1e-6, 'u' to 1e-6, 'm' to 1e-3, 'L' to 1e-3, 'R' to 1.0, 'F' to 1.0, 'k' to 1e3,
    'K' to 1e3,
    'M' to 1e6, 'G' to 1e9, 'T' to 1e12,
)
private val SCALES = INFIX_SCALES + mapOf('a' to 1e-18, 'f' to 1e-15, 'P' to 1e15, 'E' to 1e18)
private val VALUE_UNITS = setOf("f", "hz", "ω", "w", "v", "a", "h", "s", "m")
private const val MILS = 0.0000254
private const val INCHES = 0.0254

/** What letter [c] scales a value by where it stands in for the decimal point; null for other letters. */
fun infixScale(c: Char): Double? = INFIX_SCALES[c]

/** What the ending [text] of a value, such as `kHz`, multiplies it by; null where it is no unit. */
fun scaleOf(text: String): Double? {
    when (text.trimEnd()) {
        "" -> return null
        "m" -> return 1.0
        "mils" -> return MILS
        "in" -> return INCHES
    }
    val scale = SCALES[text[0]]
    val unit = (if (scale == null) text else text.substring(1)).trimEnd()
    return if (unit.isEmpty() || unit.lowercase() in VALUE_UNITS) scale ?: 1.0 else null
}

/** The value of a component split at its last number: 10 in `about 10 k`. A letter in the number becomes its point. */
private class SplitValue(text: String) {
    val before: String
    val digits: String
    val after: String

    init {
        val last = text.indexOfLast(Char::isDecimal)
        val ending = text.substring(last + 1)
        var infix: Char? = null
        var i = last
        while (i >= 0) {
            val c = text[i]
            if (!c.isDecimal() && c != '.' && c != ',') {
                val isInfix = infix == null && (i > 0 || ending.isEmpty()) && infixScale(c) != null && scaleOf(c + ending) != null
                if (!isInfix) break
                infix = c
            }
            i--
        }
        before = if (last < 0) text else text.substring(0, i + 1)
        val number = if (last < 0) "" else text.substring(i + 1, last + 1)
        digits = if (infix == null) number else number.replace(infix, '.')
        after = if (last < 0) "" else (infix?.toString() ?: "") + ending
    }

    val number: Double? get() = plainNumber(digits)?.let(::parseDouble)
}

private const val THOUSANDS = 3

/**
 * [digits] with its thousands separators gone and a point for its decimal separator, told apart by where they stand.
 * Null where separators stand in places that make no sense.
 */
private fun plainNumber(digits: String): String? {
    val marks = digits.filterNot(Char::isDecimal)
    if (marks.isEmpty()) return digits
    val last = marks.last()
    val other = if (last == '.') ',' else '.'
    val lastAt = digits.lastIndexOf(last)
    val followers = digits.length - lastAt - 1
    val isAlone = marks.length == 1
    val isDecimal = if (isAlone) {
        followers != THOUSANDS || (lastAt == 1 && digits[0] == '0') || last == '.'
    } else {
        marks[marks.length - 2] !=
            last
    }
    val decimal = if (isDecimal || followers != THOUSANDS) last else other
    val thousands = if (decimal == '.') ',' else '.'
    val whole = digits.substringBefore(decimal)
    val isSound = digits.count { it == decimal } <= 1 && thousands !in digits.substringAfter(decimal, "") &&
        whole.split(thousands).drop(1).all { it.length == THOUSANDS }
    return if (isSound) digits.replace(thousands.toString(), "").replace(decimal, '.') else null
}

/** Compares two values of components by size: 1K5 equals 1.5K and comes before 10K. */
fun compareValues(first: String, second: String): Int {
    val a = SplitValue(unescaped(first))
    val b = SplitValue(unescaped(second))
    val start = a.before.compareTo(b.before, ignoreCase = true)
    if (start != 0) return if (start < 0) -1 else 1
    val firstScale = scaleOf(a.after)
    val secondScale = scaleOf(b.after)
    val size = ((a.number ?: 0.0) * (firstScale ?: 1.0)).compareTo((b.number ?: 0.0) * (secondScale ?: 1.0))
    if (size != 0 || firstScale != null || secondScale != null) return size
    return a.after.compareTo(b.after, ignoreCase = true)
}

/** The number a component's [value] means, its letters and unit counted in; null where it is no number. */
fun valueNumber(value: String): Double? {
    val split = SplitValue(unescaped(value))
    if (split.before.isNotBlank()) return null
    val number = split.number ?: return null
    return if (split.after.isEmpty()) number else scaleOf(split.after)?.let { number * it }
}

/** [name] so written that names are the same where they differ only in ways that are easy to overlook, as `+3V3` and `3.3v`. */
fun lookalike(name: String): String {
    val split = SplitValue(name.trim())
    val before = if (split.before == "+") "" else split.before
    return (before + split.digits + split.after.replace('\u00B5', 'u').replace('\u03BC', 'u')).lowercase()
}
