package dittotrace.drawing

import dittotrace.maths.rounded

/** A colour, its parts from 0 to 1. */
data class Color(val red: Double, val green: Double, val blue: Double, val alpha: Double = 1.0) : Comparable<Color> {
    val isUnspecified: Boolean get() = this == UNSPECIFIED

    override fun compareTo(other: Color): Int = compareValuesBy(this, other, { it.red }, { it.green }, { it.blue }, { it.alpha })

    fun toHex(): String = "#" + listOf(red, green, blue, alpha).joinToString("") {
        (it * FULL).rounded().toString(HEX).uppercase().padStart(2, '0')
    }

    /** The colour as `rgb(…)`, or as `rgba(…)` where it lets something through. */
    fun toCss(): String {
        val parts = listOf(red, green, blue).joinToString(", ") { (it * FULL).rounded().toString() }
        val byte = (alpha * FULL).rounded()
        if (byte == FULL.toInt()) return "rgb($parts)"
        val thousandths = (byte * THOUSAND / FULL).rounded()
        return "rgba($parts, 0.${thousandths.toString().padStart(DECIMALS, '0')})"
    }

    companion object {
        /** The colour of what is drawn in the colour of its layer. */
        val UNSPECIFIED: Color = Color(0.0, 0.0, 0.0, 0.0)

        fun ofBytes(red: Int, green: Int, blue: Int, alpha: Double = 1.0): Color = Color(red / FULL, green / FULL, blue / FULL, alpha)

        /** The colour written `#RRGGBB` or `#RRGGBBAA`, or as `rgb(…)` or `rgba(…)`. */
        fun parse(text: String): Color? {
            val name = text.trim()
            return if (name.startsWith('#')) ofHex(name.substring(1)) else ofFunction(name)
        }

        private fun ofHex(digits: String): Color? {
            val value = digits.toLongOrNull(HEX)?.takeIf { digits.length == RGB_DIGITS || digits.length == RGB_DIGITS + 2 } ?: return null
            val whole = if (digits.length == RGB_DIGITS) (value shl BYTE_BITS) or BYTE else value
            fun part(shift: Int) = ((whole shr shift * BYTE_BITS) and BYTE).toInt()
            return ofBytes(part(shift = 3), part(2), part(1), part(0) / FULL)
        }

        private fun ofFunction(text: String): Color? {
            val parts = text.substringAfter('(', "").substringBefore(')').split(',').map { it.trim().toDoubleOrNull() ?: return null }
            if (!text.startsWith("rgb") || parts.size !in 3..4) return null
            fun part(index: Int) = parts[index].coerceIn(0.0, FULL) / FULL
            val alpha = parts.getOrElse(3) { 1.0 }
            return Color(part(0), part(1), part(2), alpha.coerceIn(0.0, 1.0))
        }

        private const val FULL = 255.0
        private const val HEX = 16
        private const val THOUSAND = 1000
        private const val DECIMALS = 3
        private const val RGB_DIGITS = 6
        private const val BYTE_BITS = 8
        private const val BYTE = 0xFFL
    }
}
