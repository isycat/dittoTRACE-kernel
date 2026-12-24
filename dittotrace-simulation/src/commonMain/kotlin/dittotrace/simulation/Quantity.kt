package dittotrace.simulation

import dittotrace.syntax.formatSixDigits
import dittotrace.syntax.parseDouble
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10

/** How a number names a power of ten: M is a million in SI, but a thousandth in SPICE, which writes Meg. */
enum class Notation { SI, SPICE }

/** A number as text holds it: [digits] · 10^[exponent], where the exponent counts the unit prefix too. */
internal class Quantity private constructor(val digits: String, val exponent: Int, private val whole: Long?, private val places: Long?) {
    val value: Double get() = (parseDouble(digits) ?: 0.0) * tenTo(exponent)

    /** The number where it is a whole one. */
    val wholeValue: Int? get() = if (whole == null || (places ?: 0) != 0L || exponent < 0) null else whole.toInt() * tenTo(exponent).toInt()

    companion object {
        /** The quantity that [text] is from end to end; null where it is none, or has a prefix but no digits. */
        fun of(text: String, notation: Notation = Notation.SI): Quantity? = QuantityScanner(text, isWhole = false, notation).run {
            if (scan(0) != text.length || digitsEnd == 0) return null
            val exponent = if (exponentStart < 0) 0 else text.substring(exponentStart, exponentEnd).toIntOrNull() ?: return null
            val digits = text.substring(0, digitsEnd)
            val point = digits.indexOf('.')
            val whole = longOf(if (point < 0) digits else digits.substring(0, point)) ?: return null
            val places = longOf(if (point < 0) "" else digits.substring(point + 1)) ?: return null
            Quantity(
                digits,
                exponent + (POWERS[prefix.toPrefixKey(notation)] ?: 0),
                if (digits[0] == '.' || digits == "-") null else whole,
                places,
            )
        }

        /** The number that [digits] spell, 0 for none; null where a [Long] is too small for it. */
        private fun longOf(digits: String): Long? = if (digits.trimStart('+', '-').isEmpty()) 0 else digits.toLongOrNull()

        private fun String.toPrefixKey(notation: Notation) = if (notation == Notation.SI) this else SPICE_KEYS[lowercase()] ?: ""
    }
}

/** Finds the parts of a number: digits, an exponent, a unit prefix and, in SPICE, letters that mean nothing. */
internal class QuantityScanner(private val text: String, private val isWhole: Boolean, private val notation: Notation) {
    var digitsEnd = 0
        private set
    var exponentStart = -1
        private set
    var exponentEnd = -1
        private set
    var prefix = ""
        private set

    /** Where the number that starts at [start] ends. */
    fun scan(start: Int): Int {
        var at = significand(start)
        digitsEnd = at
        if (at < text.length && text[at] in "eE") {
            exponentStart = ++at
            if (at < text.length && text[at] in "+-") at++
            at = digits(at)
            exponentEnd = at
        }
        prefix = prefixAt(at)
        at += prefix.length
        if (notation == Notation.SPICE) while (at < text.length && (text[at] in 'a'..'z' || text[at] in 'A'..'Z')) at++
        return at
    }

    private fun significand(start: Int): Int {
        val unsigned = if (start < text.length && text[start] in "+-") start + 1 else start
        val end = digits(unsigned)
        val hasPoint = end < text.length && text[end] == '.'
        return when {
            end > unsigned -> if (isWhole || !hasPoint) end else digits(end + 1)
            isWhole || start == text.length -> start
            text[start] == '.' -> digits(start + 1)
            text[start] == '-' -> start + 1
            else -> start
        }
    }

    private fun digits(start: Int): Int {
        var at = start
        while (at < text.length && text[at] in '0'..'9') at++
        return at
    }

    private fun prefixAt(at: Int): String {
        if (notation ==
            Notation.SI
        ) {
            return if (at < text.length &&
                text[at] in if (isWhole) "kKMGTPE" else "afpnumkKMGTPE"
            ) {
                text.substring(at, at + 1)
            } else {
                ""
            }
        }
        val known = if (isWhole) SPICE_WHOLE_PREFIXES else SPICE_PREFIXES
        return known.firstOrNull { text.startsWith(it, at, ignoreCase = true) }.orEmpty()
    }
}

private val POWERS =
    mapOf(
        "a" to -18, "f" to -15, "p" to -12, "n" to -9, "u" to -6, "m" to -3, "k" to 3, "K" to 3, "M" to 6, "G" to 9, "T" to 12, "P" to 15,
        "E" to 18,
    )
private val SPICE_KEYS = mapOf(
    "f" to "f",
    "p" to "p",
    "n" to "n",
    "u" to "u",
    "m" to "m",
    "k" to "k",
    "meg" to "M",
    "g" to "G",
    "t" to "T",
)
private val SPICE_PREFIXES = listOf("f", "p", "n", "u", "Meg", "m", "k", "G", "T")
private val SPICE_WHOLE_PREFIXES = listOf("k", "Meg", "G", "T")

/** Whether [text] is a number, or nothing, as the fields of a model hold it. */
fun isQuantity(text: String, isWhole: Boolean = false, notation: Notation = Notation.SI): Boolean =
    QuantityScanner(text, isWhole, notation).scan(0) == text.length

/** The number that [text] in SI notation stands for; null where it is none. */
fun quantityValue(text: String): Double? = Quantity.of(text)?.value

/** The whole number that [text] in SI notation stands for; null where it is none. */
fun wholeQuantity(text: String): Int? = Quantity.of(text)?.wholeValue

/** [text] with its number written in the notation [to]; text that is no number stays as it is. */
fun convertNotation(text: String, from: Notation, to: Notation): String {
    val quantity = Quantity.of(text.replace(',', '.'), from) ?: return text
    val prefix = prefixFor(quantity.exponent.toDouble(), to)
    return formatSixDigits((parseDouble(quantity.digits) ?: 0.0) * tenTo(quantity.exponent - prefix.power)) + prefix.text
}

/** [text] as SPICE reads it. */
fun spiceQuantity(text: String): String = if (isPlainNumber(text)) text else convertNotation(text, Notation.SI, Notation.SPICE)

/** [value] with six digits and the SI prefix that suits it. */
fun normalizedQuantity(value: Double): String {
    val prefix = prefixFor(log10(abs(value)), Notation.SI)
    return formatSixDigits(value / tenTo(prefix.power)) + prefix.text
}

/** Whether [text] is digits and points alone, which read the same in both notations. */
internal fun isPlainNumber(text: String): Boolean = text.all { it == '.' || it in '0'..'9' }

private class Prefix(val power: Int, val text: String, val spice: String? = text)

private val PREFIXES =
    listOf(
        Prefix(-18, "a", null), Prefix(-15, "f"), Prefix(-12, "p"), Prefix(-9, "n"), Prefix(-6, "u"), Prefix(-3, "m"), Prefix(0, ""),
        Prefix(3, "k"), Prefix(6, "M", "Meg"), Prefix(9, "G"), Prefix(12, "T"), Prefix(15, "P", null), Prefix(18, "E", null),
    )
private val NO_PREFIX = Prefix(0, "")
private const val STEP = 3
private const val LARGEST_SI = 21.0

/** A whole femto counts as a thousand atto, as KiCad writes it. */
private const val FEMTO = -15.0

private fun prefixFor(exponent: Double, notation: Notation): Prefix {
    val index =
        when {
            exponent.isNaN() || exponent < PREFIXES[0].power || exponent > LARGEST_SI -> return NO_PREFIX
            exponent == FEMTO && notation == Notation.SI -> 0
            exponent == LARGEST_SI -> PREFIXES.lastIndex
            else -> floor((exponent - PREFIXES[0].power) / STEP).toInt()
        }
    val prefix = PREFIXES[index]
    return when {
        notation == Notation.SI -> prefix
        prefix.spice == null -> NO_PREFIX
        else -> Prefix(prefix.power, prefix.spice)
    }
}

/** The double nearest to 10^[power]. */
internal fun tenTo(power: Int): Double = if (power == 0) 1.0 else parseDouble("1e$power") ?: 1.0
