package dittotrace.simulation

/** What the value of a parameter is. */
enum class ParameterKind { YES_NO, WHOLE, NUMBER, COMPLEX, TEXT, NUMBERS }

/** Where a parameter belongs when parameters are shown. [SUPERFLUOUS] ones are other names for a parameter of the same id. */
enum class ParameterGroup {
    PRINCIPAL,
    GEOMETRY,
    AC,
    DC,
    CAPACITANCE,
    TEMPERATURE,
    NOISE,
    DISTRIBUTED_QUANTITIES,
    LIMITING_VALUES,
    S_PARAMETERS,
    ADVANCED,
    FLAGS,
    WAVEFORM,
    INITIAL_CONDITIONS,
    SUPERFLUOUS,
}

/**
 * One parameter of a model. [isOnItem] tells that it stands in SPICE's line for the part rather than in its `.model` line,
 * [isOnlyRead] that the simulator works it out itself. [modelName] and [itemName] are what SPICE calls it in those lines,
 * where that is not [name]. A name that ends in `_` is that of a model's parameter when the part has one of the same name.
 */
class Parameter(
    val name: String,
    val kind: ParameterKind = ParameterKind.NUMBER,
    val unit: String = "",
    val default: String = "",
    val description: String = "",
    val group: ParameterGroup = ParameterGroup.PRINCIPAL,
    val id: Int = 0,
    val isOnItem: Boolean = false,
    val isOnlyRead: Boolean = false,
    val modelName: String = "",
    val itemName: String = "",
    val choices: List<String> = emptyList(),
) {
    /** The name without the `_` that sets it apart. */
    val plainName: String get() = name.removeSuffix("_")
}

/** The parameters of a model in order, found by name whatever the case of its letters. */
class ParameterTable internal constructor(val all: List<Parameter>) {
    private val byName = firstByName(all.indices)
    private val settable by lazy { firstByName(all.indices.filter { !all[it].isOnItem && all[it].group != ParameterGroup.SUPERFLUOUS }) }

    val size: Int get() = all.size

    operator fun get(index: Int): Parameter = all[index]

    /** The place of the parameter [name], or that of `name_` where no other has the name; -1 where there is neither. */
    fun indexOf(name: String): Int = byName.placeOf(name)

    /** The place of the parameter that [name] sets in a `.model` line; -1 for none. */
    internal fun modelIndexOf(name: String): Int {
        val direct = settable.placeOf(name)
        if (direct >= 0) return direct
        val other = all.firstOrNull { !it.isOnItem && it.name.equals(name, ignoreCase = true) } ?: return -1
        return all.indexOfFirst { it.group != ParameterGroup.SUPERFLUOUS && it.id == other.id }
    }

    private fun Map<String, Int>.placeOf(name: String): Int = name.lowercase().let { this[it] ?: this[it + "_"] ?: -1 }

    private fun firstByName(places: Iterable<Int>): Map<String, Int> {
        val map = HashMap<String, Int>()
        for (i in places) map.getOrPut(all[i].name.lowercase()) { i }
        return map
    }

    internal companion object {
        val EMPTY = ParameterTable(emptyList())
    }
}
