package dittotrace.board.rules

import dittotrace.model.Layer
import dittotrace.model.matchesWildcards
import dittotrace.nets.NetClassSum

/** What a measure in a rule is of. */
enum class RuleUnit(val symbol: String, internal val scale: Double) {
    MIL("mil", scale = 25_400.0),
    MILLIMETRE("mm", scale = 1e6),
    INCH("in", scale = 25_400_000.0),
    DEGREE("deg", scale = 1.0),
    FEMTOSECOND("fs", scale = 1e3),
    PICOSECOND("ps", scale = 1e6),
    ;

    val isTime: Boolean get() = this == FEMTOSECOND || this == PICOSECOND
}

/** What a part of a condition comes to. Lengths are in nanometres, angles in degrees and times in attoseconds. */
internal sealed class RuleValue {
    /** The value in a calculation, where anything but a number counts as 0. */
    open val number: Double get() = 0.0

    open val text: String get() = ""

    /** Whether this equals [other], the right side of the comparison; null where neither yes nor no holds. */
    abstract fun equalTo(other: RuleValue): Boolean?

    val isTrue: Boolean get() = number != 0.0

    /** What an item without the property has. No comparison with it holds. */
    data object Missing : RuleValue() {
        override fun equalTo(other: RuleValue): Boolean? = null
    }

    /** A property that is there and not set. */
    data object Unset : RuleValue() {
        override fun equalTo(other: RuleValue): Boolean? = if (other === Missing) null else other === Unset
    }

    data class Number(override val number: Double, val unit: RuleUnit? = null) : RuleValue() {
        override fun equalTo(other: RuleValue): Boolean? = when (other) {
            Missing -> null
            is Number -> number == other.number
            else -> false
        }
    }

    open class Text(override val text: String, val isPattern: Boolean = false) : RuleValue() {
        override fun equalTo(other: RuleValue): Boolean? = when (other) {
            Missing -> null
            is Text -> other.fits(text)
            else -> false
        }

        fun fits(name: String): Boolean =
            if (isPattern) matchesWildcards(text, name, ignoreCase = true) else name.equals(text, ignoreCase = true)
    }

    /** A layer, which has the name KiCad gives it and the one it has on the board. */
    class OnLayer(private val layer: Layer, name: String) : Text(name) {
        override fun equalTo(other: RuleValue): Boolean? = when {
            other === Missing -> null
            matchesWildcards(other.text, text) -> true
            else -> layer.isOnBoard && matchesWildcards(other.text, layer.fileName)
        }
    }

    /** What a pin does, by its name in files or in dialogs. */
    class PinType(name: String) : Text(name) {
        override fun equalTo(other: RuleValue): Boolean? {
            if (other === Missing) return null
            return listOfNotNull(text, LABELS[text]).any { it.equals(other.text, ignoreCase = true) || matchesWildcards(other.text, it) }
        }

        private companion object {
            val LABELS = mapOf(
                "tri_state" to "Tri-state",
                "power_in" to "Power input",
                "power_out" to "Power output",
                "no_connect" to "Unconnected",
            )
        }
    }

    /** Several classes that count as one, which is equal to the name of each of them. */
    class Classes(private val names: List<String>, name: String) : Text(name) {
        override fun equalTo(other: RuleValue): Boolean? = when (other) {
            Missing -> null
            is Classes -> names == other.names
            is Text -> names.any(other::fits) || other.fits(text)
            else -> false
        }
    }

    companion object {
        val YES: RuleValue = Number(1.0)
        val NO: RuleValue = Number(0.0)
        private val EMPTY = Text("")

        fun of(value: Boolean): RuleValue = if (value) YES else NO

        fun of(value: Int?): RuleValue = if (value == null) Unset else Number(value.toDouble())

        fun of(value: Double?): RuleValue = if (value == null) Unset else Number(value)

        fun of(value: String): RuleValue = if (value.isEmpty()) EMPTY else Text(value)

        fun of(classes: NetClassSum): RuleValue = Classes(classes.classes.map { it.name }, classes.name)
    }
}
