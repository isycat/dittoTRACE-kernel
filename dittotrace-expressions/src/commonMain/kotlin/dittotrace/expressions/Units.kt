package dittotrace.expressions

/** A unit that can follow a number in an expression. */
enum class MeasureUnit(val symbols: List<String>, internal val millimeters: Double = 1.0) {
    MILLIMETER(listOf("mm")),
    CENTIMETER(listOf("cm"), millimeters = 10.0),
    MICROMETER(listOf("um"), millimeters = 0.001),
    INCH(listOf("in", "\""), millimeters = 25.4),
    MIL(listOf("mil", "mils", "thou"), millimeters = 25.4 / 1000),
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
internal fun scaleOf(letter: Char): Double? = SCALES[letter]

private val SCALES: Map<Char, Double> = mapOf(
    'a' to 1e-18,
    'f' to 1e-15,
    'p' to 1e-12,
    'n' to 1e-9,
    'u' to 1e-6,
    '\u00B5' to 1e-6,
    '\u03BC' to 1e-6,
    'm' to 1e-3,
    'R' to 1.0,
    'F' to 1.0,
    'k' to 1e3,
    'K' to 1e3,
    'M' to 1e6,
    'G' to 1e9,
    'T' to 1e12,
    'P' to 1e15,
    'E' to 1e18,
)
