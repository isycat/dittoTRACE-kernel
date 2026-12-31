package dittotrace.expressions

/** A unit that can follow a number in an expression. */
enum class MeasureUnit(val symbols: List<String>, internal val millimeters: Double = 1.0) {
    MILLIMETER(listOf("mm")),
    CENTIMETER(listOf("cm"), 10.0),
    MICROMETER(listOf("um"), 1.0 / 1000.0),
    INCH(listOf("in", "\""), 25.4),
    MIL(listOf("mil", "mils", "thou"), 25.4 / 1000.0),
    DEGREE(listOf("deg", "°")),
    PICOSECOND(listOf("ps")),
    FEMTOSECOND(listOf("fs")),
    PICOSECONDS_PER_MILLIMETER(listOf("ps/mm")),
    PICOSECONDS_PER_CENTIMETER(listOf("ps/cm")),
    PICOSECONDS_PER_INCH(listOf("ps/in")),
    ;

    /** How many of this one of [other] is. */
    internal fun per(other: MeasureUnit): Double = if (this == other) 1.0 else other.millimeters * (1.0 / millimeters)

    companion object {
        private val BY_SYMBOL = entries.flatMap { unit -> unit.symbols.map { it to unit } }.toMap()

        fun ofSymbol(symbol: String): MeasureUnit? = BY_SYMBOL[symbol]

        internal fun startsWithSymbol(text: String, at: Int): Boolean = BY_SYMBOL.keys.any { text.startsWith(it, at) }
    }
}

/** What a letter after a number multiplies it by. R and F only stand in for the point, as in 4R7. */
internal fun scaleOf(letter: Char): Double? = when (letter) {
    'a' -> 1e-18
    'f' -> 1e-15
    'p' -> 1e-12
    'n' -> 1e-9
    'u', '\u00B5', '\u03BC' -> 1e-6
    'm' -> 1e-3
    'R', 'F' -> 1.0
    'k', 'K' -> 1e3
    'M' -> 1e6
    'G' -> 1e9
    'T' -> 1e12
    'P' -> 1e15
    'E' -> 1e18
    else -> null
}
