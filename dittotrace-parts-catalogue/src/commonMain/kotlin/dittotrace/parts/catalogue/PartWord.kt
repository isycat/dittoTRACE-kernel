package dittotrace.parts.catalogue

import dittotrace.model.valueNumber
import kotlin.math.abs

/** Tells values from other words, so that `4k7` finds `4.7kΩ` and `100n` finds `100nF`. */
internal class PartWord(text: String) {
    val text: String = text.lowercase().trim('±', '(', ')', ',', ';')
    private val unit: Char? = this.text.lastOrNull()?.let { UNITS[it] }

    /** Sizes as 0603 are words, and so is a number alone. */
    val value: Double? = text.trim('±', '(', ')', ',', ';').takeIf { it.any(Char::isDigit) && it.any(Char::isLetter) }?.let(::numberOf)

    fun isSameValueAs(other: PartWord): Boolean {
        val a = value ?: return false
        val b = other.value ?: return false
        return (unit == null || other.unit == null || unit == other.unit) && abs(a - b) <= TOLERANCE * maxOf(abs(a), abs(b))
    }

    companion object {
        /** What the last letter says that a value measures. Those that also scale a value say nothing. */
        private val UNITS =
            mapOf('ω' to 'r', 'Ω' to 'r', 'r' to 'r', 'f' to 'f', 'h' to 'h', 'v' to 'v', 'a' to 'a', 'w' to 'w', 'z' to 'z')
        private const val TOLERANCE = 1e-6

        /** An ohm has two signs, and is often spelled out. */
        private fun numberOf(text: String): Double? = valueNumber(text.replace('\u2126', 'Ω').replace(OHM, "Ω"))

        private val OHM = Regex("ohms?$", RegexOption.IGNORE_CASE)

        fun all(text: String): List<PartWord> = text.split(' ', '\t', '\n', ',', ';', '/', '@').map(::PartWord).filter {
            it.text.isNotEmpty()
        }
    }
}
