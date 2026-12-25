package dittotrace.model

/** Compares two names so that U2 comes before U10: runs of digits are compared as numbers. */
fun compareNatural(first: String, second: String, ignoreCase: Boolean = false): Int {
    var i = 0
    var j = 0
    while (i < first.length && j < second.length) {
        if (first[i].isDecimal() && second[j].isDecimal()) {
            val a = first.numberAt(i)
            val b = second.numberAt(j)
            if (a != b) return a.compareTo(b)
            i = first.endOfNumber(i)
            j = second.endOfNumber(j)
        }
        val a = first.letterAt(i++, ignoreCase)
        val b = second.letterAt(j++, ignoreCase)
        if (a != b) return if (a < b) -1 else 1
    }
    // One of them may have ended with a number, which the other one did too.
    return (first.length - i).coerceAtLeast(0).compareTo(0) - (second.length - j).coerceAtLeast(0).compareTo(0)
}

private fun String.endOfNumber(from: Int): Int {
    var end = from
    while (end < length && this[end].isDecimal()) end++
    return end
}

private fun String.numberAt(from: Int): Int = (from until endOfNumber(from)).fold(0) { number, i -> number * TEN + (this[i] - '0') }

private fun String.letterAt(i: Int, ignoreCase: Boolean): Char = getOrElse(i) { NOTHING }.let { if (ignoreCase) it.uppercaseChar() else it }

/** [compareNatural], telling apart names that differ only in the zeros before a number. */
val NATURAL_ORDER: Comparator<String> = Comparator { a, b ->
    val order = compareNatural(a, b)
    if (order != 0) order else a.compareTo(b)
}

internal fun Char.isDecimal() = this in '0'..'9'

/** The number at the end of [text], 0 where there is none. */
fun trailingNumber(text: String): Int {
    var number = 0
    for (c in text.substring(text.trimEnd(Char::isDecimal).length)) number = number * TEN + (c - '0')
    return number
}

/** Whether [text] fits [pattern], in which `*` stands for any text and `?` for any one character. */
fun matchesWildcards(pattern: String, text: String, ignoreCase: Boolean = false): Boolean {
    var p = 0
    var t = 0
    var star = -1
    var starText = 0
    while (t < text.length) {
        val c = pattern.getOrNull(p)
        when {
            c == '*' -> {
                star = p++
                starText = t
            }
            c != null && (c == '?' || c.equals(text[t], ignoreCase)) -> {
                p++
                t++
            }
            star < 0 -> return false
            else -> {
                p = star + 1
                t = ++starText
            }
        }
    }
    while (p < pattern.length && pattern[p] == '*') p++
    return p == pattern.length
}

internal const val TEN = 10
private const val NOTHING = '\u0000'
