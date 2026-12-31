package dittotrace.gerber

import dittotrace.syntax.formatPlaces

/** How Gerber files are written. */
data class GerberFormat(
    /** How many digits of a millimetre coordinates have after the point: 5 or 6. */
    val decimals: Int = 6,
    /** Whether attributes are commands of the X2 format. Older readers pass over them where they are comments. */
    val isExtended: Boolean = true,
    /** Whether objects say which net, part and pin they are of. */
    val hasNets: Boolean = true,
    /** Whether apertures can be of any shape. Without that, areas are drawn in their place, for readers that know no macros. */
    val hasMacros: Boolean = true,
) {
    /** The [attribute] as a line of a file. */
    fun line(attribute: String): String = if (isExtended) "%$attribute*%\n" else "G04 #@! $attribute*\n"
}

/** This text as a field of a Gerber file: what separates fields and all beyond ASCII is written as codes. */
fun gerberField(text: String): String = buildString {
    for (c in text) if (c in SEPARATORS || c.code > LAST_PLAIN) append("\\u").append(c.hex()) else append(c)
}

private fun Char.hex() = code.toString(HEX).uppercase().padStart(CODE_LENGTH, '0')

/** A length in nanometres, in millimetres. */
internal fun millimetres(length: Int): String {
    val size = if (length < 0) -length.toLong() else length.toLong()
    val whole = (size / NANOMETRES).toString()
    return (if (length < 0) "-" else "") + whole + "." + (size % NANOMETRES).toString().padStart(PLACES, '0')
}

internal fun places(value: Double): String = formatPlaces(value, PLACES)

private const val SEPARATORS = "\\%*,"
private const val LAST_PLAIN = 0x7F
private const val HEX = 16
private const val CODE_LENGTH = 4
private const val NANOMETRES = 1_000_000L
private const val PLACES = 6
