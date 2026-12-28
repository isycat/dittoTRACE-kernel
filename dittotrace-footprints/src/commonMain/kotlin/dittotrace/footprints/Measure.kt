package dittotrace.footprints

import dittotrace.maths.rounded

/** A length of a part as its datasheet gives it, in nanometres: from [least] to [most], and mostly [usual]. */
data class Measure(val least: Int, val usual: Int, val most: Int) {
    constructor(exact: Int) : this(exact, exact, exact)

    init {
        require(least in 0..usual && usual <= most) { "A length goes from its least to its most: $least, $usual, $most" }
    }

    companion object {
        /**
         * Reads a length as datasheets write them: `3.9`, `3.8-4.0`, `3.8..3.9..4.0`, `3.9±0.1`, `3.9 +0.1/-0.2`, with a point or a
         * comma, and with `mm`, `mil` or `in` after it. Null where it is none of these.
         */
        fun parse(text: String): Measure? {
            val unit = UNITS.entries.find { text.trim().endsWith(it.key, ignoreCase = true) }
            val plain = text.trim().let { if (unit == null) it else it.dropLast(unit.key.length) }
                .replace(',', '.').replace(Regex("\\s+"), "").replace("+/-", "±").replace("+-", "±").replace('−', '-').replace('–', '-')
            val lengths = numbers(plain)?.map { (it * (unit?.value ?: MILLIMETRE)) }?.takeIf { all -> all.all { it in 0.0..LONGEST } }
            val (least, usual, most) = lengths?.map { it.rounded() } ?: return null
            return if (usual in least..most) Measure(least, usual, most) else null
        }

        /** The least, the usual and the most that [text] says. */
        private fun numbers(text: String): List<Double>? = EITHER_WAY.matchEntire(text)?.let { match ->
            val (usual, off) = match.destructured.let { (a, b) -> a.toDouble() to b.toDouble() }
            listOf(usual - off, usual, usual + off)
        } ?: UP_AND_DOWN.matchEntire(text)?.let { match ->
            val usual = match.groupValues[1].toDouble()
            val offs = match.groupValues.drop(2).map { it.toDouble() }
            listOf(usual + minOf(offs.min(), 0.0), usual, usual + maxOf(offs.max(), 0.0))
        } ?: listed(text)

        private fun listed(text: String): List<Double>? {
            val parts = text.split(Regex("\\.{2,3}|-|…")).map { it.toDoubleOrNull() ?: return null }
            return when (parts.size) {
                1 -> listOf(parts[0], parts[0], parts[0])
                2 -> listOf(parts[0], (parts[0] + parts[1]) / 2, parts[1])
                THREE -> parts
                else -> null
            }
        }

        private const val THREE = 3
        private const val NUMBER = "(\\d*\\.?\\d+)"
        private val EITHER_WAY = Regex("$NUMBER±$NUMBER")
        private val UP_AND_DOWN = Regex("$NUMBER([+-]\\d*\\.?\\d+)/?([+-]\\d*\\.?\\d+)")
        private const val MILLIMETRE = 1e6
        private const val INCH = 25.4e6
        private const val LONGEST = 1e9
        private const val MIL = INCH / 1000
        private val UNITS = linkedMapOf("mm" to MILLIMETRE, "mils" to MIL, "mil" to MIL, "inch" to INCH, "in" to INCH, "\"" to INCH)
    }
}
