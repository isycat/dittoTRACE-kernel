package dittotrace.parts.catalogue

import dittotrace.model.LibraryId

/** What parts come in, told from the many ways to write it: `R_0603_1608Metric`, `C0603` and `0603` are one. */
internal object PartCase {
    enum class Likeness { SAME, UNKNOWN, DIFFERENT }

    /** Sizes of chips in hundredths of an inch, with those of 01005 and the like, and what they are in millimetres. */
    private val CHIPS = mapOf(
        "01005" to "0402", "0201" to "0603", "0402" to "1005", "0603" to "1608", "0805" to "2012", "1008" to "2520", "1206" to "3216",
        "1210" to "3225", "1806" to "4516", "1808" to "4520", "1812" to "4532", "2010" to "5025", "2512" to "6332",
    )
    private val KIND = Regex("^(CP|LED|FB|RES|CAP|IND|[RCLDFQU])[_ -]?(?=[0-9])", RegexOption.IGNORE_CASE)
    private val KIND_BEFORE_NAME = Regex("^(CP|LED|[RCLDFQU])_(?=[A-Z])", RegexOption.IGNORE_CASE)

    /** The same outline under two names. */
    private val OTHER_NAMES = listOf("SOP" to "SOIC", "SO" to "SOIC", "SOT233" to "SOT23", "SOT3233" to "SOT323")

    private fun plain(text: String): String {
        val name = text.substringAfter(':').trim().replace(KIND_BEFORE_NAME, "").replace(KIND, "")
        // What follows are sizes and variants, but not in names as TO-220-3.
        return name.substringBefore('_').substringBefore('(').substringBefore(',').trim().uppercase().filter(Char::isLetterOrDigit)
    }

    private fun canonical(text: String): String {
        val name = plain(text)
        for ((other, usual) in OTHER_NAMES) {
            val rest = name.removePrefix(other)
            if (rest != name && rest.all(Char::isDigit)) return usual + rest
        }
        return name
    }

    /** The size of a chip in hundredths of an inch; null for what is no chip. */
    fun chip(text: String): String? = plain(text).takeIf { it in CHIPS }

    /** Whether [first] and [second] name the same case. Only for chips is it sure that they do not. */
    fun compare(first: String, second: String): Likeness {
        val a = canonical(first)
        val b = canonical(second)
        return when {
            a.isEmpty() || b.isEmpty() -> Likeness.UNKNOWN
            a == b -> Likeness.SAME
            a in CHIPS && b in CHIPS -> Likeness.DIFFERENT
            else -> Likeness.UNKNOWN
        }
    }

    fun compare(footprint: LibraryId, case: String): Likeness = compare(footprint.name, case)
}
