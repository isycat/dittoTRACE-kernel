package dittotrace.nets

import dittotrace.drawing.Color
import dittotrace.drawing.LineStyle

/**
 * What nets of one kind have in common. Lengths are in nanometres on the board and in schematic units for [wireWidth] and
 * [busWidth]; those that are null are left to other classes of the net. The lowest [priority] goes first.
 */
data class NetClass(
    val name: String,
    val priority: Int = -1,
    val clearance: Int? = null,
    val trackWidth: Int? = null,
    val viaDiameter: Int? = null,
    val viaDrill: Int? = null,
    val microviaDiameter: Int? = null,
    val microviaDrill: Int? = null,
    /** Those of vias between inner layers. Where they are null, such vias are like the others. */
    val buriedViaDiameter: Int? = null,
    val buriedViaDrill: Int? = null,
    val pairWidth: Int? = null,
    val pairGap: Int? = null,
    val pairViaGap: Int? = null,
    /** Whether tracks are narrow where they leave pads that they are too wide for. Null leaves it to who routes. */
    val narrowsAtPads: Boolean? = null,
    val wireWidth: Int? = null,
    val busWidth: Int? = null,
    val lineStyle: LineStyle? = null,
    val boardColor: Color = Color.UNSPECIFIED,
    val schematicColor: Color = Color.UNSPECIFIED,
    val tuningProfile: String = "",
    /** How equally long the nets are whose first class this is. Other classes of a net don't change it. */
    val equalLengths: EqualLengths = EqualLengths.NONE,
) {
    val isDefault: Boolean get() = name == DEFAULT_NAME

    /** This with what it leaves open taken from [other]. */
    fun orElse(other: NetClass): NetClass = withSizesOr(other).copy(
        wireWidth = wireWidth ?: other.wireWidth,
        busWidth = busWidth ?: other.busWidth,
        lineStyle = lineStyle ?: other.lineStyle,
        boardColor = if (boardColor == Color.UNSPECIFIED) other.boardColor else boardColor,
        schematicColor = if (schematicColor == Color.UNSPECIFIED) other.schematicColor else schematicColor,
        tuningProfile = tuningProfile.ifEmpty { other.tuningProfile },
    )

    private fun withSizesOr(other: NetClass) = copy(
        clearance = clearance ?: other.clearance,
        trackWidth = trackWidth ?: other.trackWidth,
        viaDiameter = viaDiameter ?: other.viaDiameter,
        viaDrill = viaDrill ?: other.viaDrill,
        microviaDiameter = microviaDiameter ?: other.microviaDiameter,
        microviaDrill = microviaDrill ?: other.microviaDrill,
        buriedViaDiameter = buriedViaDiameter ?: other.buriedViaDiameter,
        buriedViaDrill = buriedViaDrill ?: other.buriedViaDrill,
        pairWidth = pairWidth ?: other.pairWidth,
        pairGap = pairGap ?: other.pairGap,
        pairViaGap = pairViaGap ?: other.pairViaGap,
        narrowsAtPads = narrowsAtPads ?: other.narrowsAtPads,
    )

    /** This with what the default class gives to nets that have others: the sizes, but not the looks. */
    internal fun orElseDefault(default: NetClass): NetClass =
        orElse(default.copy(lineStyle = null, pairViaGap = null, boardColor = Color.UNSPECIFIED, schematicColor = Color.UNSPECIFIED))

    companion object {
        const val DEFAULT_NAME: String = "Default"

        private const val MIL = 254

        /** The class of nets that have no other. */
        val DEFAULT: NetClass = NetClass(
            DEFAULT_NAME,
            priority = Int.MAX_VALUE,
            clearance = 200_000,
            trackWidth = 200_000,
            viaDiameter = 600_000,
            viaDrill = 300_000,
            microviaDiameter = 300_000,
            microviaDrill = 100_000,
            pairWidth = 200_000,
            pairGap = 250_000,
            pairViaGap = 250_000,
            wireWidth = 6 * MIL,
            busWidth = 12 * MIL,
            lineStyle = LineStyle.SOLID,
        )
    }
}

/** All that holds for a net. [classes] are those it is made of, the first of them deciding, and [values] what they come to. */
data class NetClassSum(val classes: List<NetClass>, val values: NetClass) {
    /** The names of the classes, which is also the name that other files know the sum by. */
    val name: String get() = classes.joinToString(",") { it.name }

    /** The class that decides the value that [part] reads; null where none has one. */
    fun source(part: (NetClass) -> Any?): NetClass? = classes.find { part(it) != null }

    operator fun contains(className: String): Boolean = classes.any { it.name == className }
}
