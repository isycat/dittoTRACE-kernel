package dittotrace.model

import kotlin.math.pow

/** Columns of letters without those easily taken for digits or each other, as pins of large packages are named. */
const val CLEAR_LETTERS: String = "ABCDEFGHJKLMNPRTUVWY"
const val ALL_LETTERS: String = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"

/** How names are counted up. Letters past index [largestLetters] are taken to be a word; below zero, none are. */
class Increments(val skipsConfusingLetters: Boolean = true, val largestLetters: Int = 50) {
    /**
     * [name] with the number or letters [fromRight] parts from its end changed by [by]; null where there is no such
     * part or it cannot change so.
     */
    fun increment(name: String, by: Int, fromRight: Int = 0): String? {
        var end = name.length
        var parts = 0
        while (end > 0) {
            val last = name[end - 1]
            val kind = kindOf(last)
            var start = end
            while (start > 0 && kindOf(name[start - 1]) == kind) start--
            if (kind != Kind.OTHER && parts++ == fromRight) {
                val part = name.substring(start, end)
                val changed = if (kind == Kind.DIGIT) incrementNumber(part, by) else incrementLetters(part, by)
                return changed?.let { name.substring(0, start) + it + name.substring(end) }
            }
            end = start
        }
        return null
    }

    private enum class Kind { DIGIT, LOWER, UPPER, OTHER }

    private fun kindOf(c: Char) = when (c) {
        in '0'..'9' -> Kind.DIGIT
        in 'a'..'z' -> Kind.LOWER
        in 'A'..'Z' -> Kind.UPPER
        else -> Kind.OTHER
    }

    private fun incrementNumber(part: String, by: Int): String? {
        val number = part.toLongOrNull() ?: return null
        if ((by > 0 && number > Long.MAX_VALUE - by) || number + by < 0) return null
        val text = (number + by).toString()
        return if (part.startsWith('0')) text.padStart(part.length, '0') else text
    }

    private fun incrementLetters(part: String, by: Int): String? {
        val upper = part.uppercase()
        val letters = if (skipsConfusingLetters && upper.all { it in CLEAR_LETTERS }) CLEAR_LETTERS else ALL_LETTERS
        val index = lettersToIndex(upper, letters)
        if (index < 0 || largestLetters in 0..<index) return null
        val next = index.toLong() + by
        if (next !in 0..Int.MAX_VALUE) return null
        val text = indexToLetters(next.toInt(), letters)
        return if (part == upper) text else text.lowercase()
    }
}

/** The place of [text] among the columns A, B … Z, AA, AB … made of [letters]; -1 where it has another character. */
fun lettersToIndex(text: String, letters: String): Int {
    var index = 0
    for ((i, c) in text.withIndex()) {
        val digit = letters.indexOf(c)
        if (digit < 0) return -1
        val power = text.length - 1 - i
        index = (index + (if (power > 0) digit + 1 else digit) * letters.length.toDouble().pow(power)).toInt()
    }
    return index
}

/** The column at [index]. With [startsWithoutZero] the column after Z is AA; without it, BA, as counting in a base gives. */
fun indexToLetters(index: Int, letters: String, startsWithoutZero: Boolean = true): String {
    var text = ""
    var left = index
    do {
        text = letters[left % letters.length] + text
        left = if (startsWithoutZero) left / letters.length - 1 else left / letters.length
    } while (if (startsWithoutZero) left >= 0 else left > 0)
    return text
}
