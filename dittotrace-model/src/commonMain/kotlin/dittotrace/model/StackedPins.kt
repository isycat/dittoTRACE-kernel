package dittotrace.model

/** One entry of a list of stacked pins: a pin's number as it is, or a run of numbers behind one prefix. */
private class PinRange(val literal: String?, val prefix: String = "", val first: Long = 0, val last: Long = 0) {
    val firstNumber: String get() = literal ?: "$prefix$first"
}

private const val SPECIAL = "\\,-[]"

private fun isEscape(text: String, index: Int) = text[index] == '\\' && index + 1 < text.length && text[index + 1] in SPECIAL

/** Where [mark] is in [text] from [start] on with no backslash before it; the end of the text where it is not. */
private fun indexOfUnescaped(text: String, mark: Char, start: Int = 0): Int {
    var i = start
    while (i < text.length) {
        if (isEscape(text, i)) {
            i++
        } else if (text[i] == mark) {
            return i
        }
        i++
    }
    return text.length
}

private fun unescapedPin(text: String): String {
    if ('\\' !in text) return text
    return buildString {
        var i = 0
        while (i < text.length) {
            if (isEscape(text, i)) i++
            append(text[i++])
        }
    }
}

private fun entries(list: String) = sequence {
    var start = 0
    while (start <= list.length) {
        val end = indexOfUnescaped(list, ',', start)
        yield(list.substring(start, end))
        start = end + 1
    }
}

private fun parseEntry(text: String): PinRange? {
    val dash = indexOfUnescaped(text, '-')
    if (dash == text.length) return PinRange(unescapedPin(text))
    val from = unescapedPin(text.substring(0, dash)).trim()
    val to = unescapedPin(text.substring(dash + 1)).trim()
    val prefix = from.trimEnd(Char::isDecimal)
    val first = from.substring(prefix.length).toLongOrNull()
    val last = to.substring(to.trimEnd(Char::isDecimal).length).toLongOrNull()
    if (prefix != to.trimEnd(Char::isDecimal) || first == null || last == null || first > last) return null
    return PinRange(null, prefix, first, last)
}

/** The pins a pin's number stands for. `[1,3-5]` is four pins at one place, and any number without brackets is one. */
class StackedPins private constructor(
    private val number: String,
    private val ranges: List<PinRange>,
    val count: Int,
    val isValid: Boolean,
) {
    /** The pin whose number comes first. No run of numbers is counted out to find it. */
    val smallest: String by lazy { ranges.map { it.firstNumber }.minWithOrNull(::compareNatural) ?: number }

    fun expanded(): List<String> {
        if (ranges.isEmpty()) return listOf(number)
        return ranges.flatMap { range ->
            range.literal?.let(::listOf)
                ?: (0..range.last - range.first).map { "${range.prefix}${range.first + it}" }
        }
    }

    companion object {
        fun parse(number: String): StackedPins {
            val isList = number.length > 1 && number.first() == '[' && number.last() == ']'
            if (!isList) return StackedPins(number, emptyList(), 1, isValid = '[' !in number && ']' !in number)
            val invalid = StackedPins(number, emptyList(), 1, isValid = false)
            var count = 0L
            val ranges = mutableListOf<PinRange>()
            for (entry in entries(number.substring(1, number.length - 1))) {
                if (entry.isBlank()) continue
                val range = parseEntry(entry.trim()) ?: return invalid
                val span = range.last - range.first
                if (span >= Int.MAX_VALUE - count) return invalid
                count += span + 1
                ranges += range
            }
            return if (ranges.isEmpty()) invalid else StackedPins(number, ranges, count.toInt(), isValid = true)
        }

        /** The number of a pin that stands for all [numbers]: those of one prefix together, and three or more in a row as a run. */
        fun joined(numbers: List<String>): String {
            val (counted, others) = numbers.partition { number ->
                val digits = number.substring(number.trimEnd(Char::isDecimal).length)
                digits.isNotEmpty() && (digits == "0" || digits[0] != '0') && digits.toLongOrNull() != null
            }
            val byPrefix = counted.groupBy({ it.trimEnd(Char::isDecimal) }, { it.substring(it.trimEnd(Char::isDecimal).length).toLong() })
            val runs = byPrefix.entries.sortedBy {
                it.key
            }.flatMap { (prefix, own) -> runs(own.sorted()).map { shown(escaped(prefix), it) } }
            return (runs + others.map(::escaped)).joinToString(",", "[", "]")
        }

        private fun runs(sorted: List<Long>): List<LongRange> {
            val runs = ArrayList<LongRange>()
            for (n in sorted) {
                val last = runs.lastOrNull()
                if (last != null && last.last + 1 == n) runs[runs.lastIndex] = last.first..n else runs += n..n
            }
            return runs
        }

        private fun shown(prefix: String, run: LongRange) = when (run.last - run.first) {
            0L -> "$prefix${run.first}"
            1L -> "$prefix${run.first},$prefix${run.last}"
            else -> "$prefix${run.first}-$prefix${run.last}"
        }

        /** The entries of the [list] between the brackets, runs of numbers as they are written. */
        fun entriesToShow(list: String): List<String> = entries(list).map(::unescapedPin).toList()

        /** [number] with a backslash before each character that means something in a list of pins. */
        fun escaped(number: String): String = number.map { if (it in SPECIAL) "\\$it" else "$it" }.joinToString("")
    }
}
