package dittotrace.model

/** Compares two names so that U2 comes before U10: runs of digits are compared as numbers. */
fun compareNatural(first: String, second: String, ignoreCase: Boolean = false): Int {
    var i = 0
    var j = 0
    while (i < first.length && j < second.length) {
        if (first[i].isDecimal() && second[j].isDecimal()) {
            var a = 0
            var b = 0
            while (i < first.length && first[i].isDecimal()) a = a * TEN + (first[i++] - '0')
            while (j < second.length && second[j].isDecimal()) b = b * TEN + (second[j++] - '0')
            if (a != b) return if (a < b) -1 else 1
        }
        val c = first.getOrElse(i) { NOTHING }
        val d = second.getOrElse(j) { NOTHING }
        val a = if (ignoreCase) c.uppercaseChar() else c
        val b = if (ignoreCase) d.uppercaseChar() else d
        if (a != b) return if (a < b) -1 else 1
        if (i < first.length) i++
        if (j < second.length) j++
    }
    return when {
        j < second.length -> -1
        i < first.length -> 1
        else -> 0
    }
}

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
