package dittotrace.schematic.simulation

import dittotrace.netlist.NetlistSource
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.named
import dittotrace.simulation.Decomposition
import dittotrace.simulation.ModelField
import dittotrace.simulation.UnitPins

/** What the units of a part say together about how it is simulated. */
internal class PartUnits(private val source: NetlistSource, private val models: SymbolModels) {
    fun hasUnits(it: PlacedSymbol) = (source.symbols.drawn(it)?.unitCount ?: 1) > 1

    /** The symbol and then the others that are units of the same part. */
    private fun units(it: PlacedSymbol): List<PlacedSymbol> =
        if (hasUnits(it)) listOf(it) + source.unitsOf(it).filter { other -> other.symbol.id != it.symbol.id } else listOf(it)

    /** How the part is simulated that the symbol is a unit of. The symbol says so itself, or else any other unit does. */
    fun decomposition(it: PlacedSymbol): Decomposition {
        val text = units(it).firstNotNullOfOrNull { unit -> models.text(unit, ModelField.DECOMPOSITION).ifEmpty { null } }
        return Decomposition.parse(text.orEmpty())
    }

    /** The fields `Sim.Pins` of all units of the part in one, where the first unit that joins a pin has its say. */
    fun joinedPins(it: PlacedSymbol): String {
        if (!hasUnits(it)) return ""
        val pins = LinkedHashMap<String, String>()
        for (unit in units(it)) {
            for (word in models.text(unit, ModelField.PINS).split(' ', '\t', '\r', '\n')) {
                val split = word.indexOf('=')
                if (split >= 0) pins.getOrPut(word.substring(0, split)) { word.substring(split + 1) }
            }
        }
        return pins.entries.joinToString(" ") { (number, pin) -> "$number=$pin" }
    }

    /** The pins that each unit of the part joins, in the order of the units; null where one cannot be read. */
    fun unitPins(it: PlacedSymbol, problems: MutableList<String>): List<UnitPins>? {
        if (!hasUnits(it)) return emptyList()
        return units(it).filter { unit -> unit.symbol.fields.named(ModelField.PINS) != null }.distinctBy { unit -> unit.unit }
            .map { unit -> UnitPins.parse(models.text(unit, ModelField.PINS), unit.unit, source.reference(it), problems) ?: return null }
            .filter { unit -> unit.pins.isNotEmpty() }
            .sortedBy { unit -> unit.unit }
    }
}
