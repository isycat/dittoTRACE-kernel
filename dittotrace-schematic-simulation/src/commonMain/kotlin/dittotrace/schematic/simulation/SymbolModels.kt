package dittotrace.schematic.simulation

import dittotrace.model.compareNatural
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.SchematicTexts
import dittotrace.schematic.TextOwner
import dittotrace.schematic.named
import dittotrace.simulation.ModelField
import dittotrace.simulation.ModelInput
import dittotrace.simulation.ModelLibraries
import dittotrace.simulation.NamedModel

/** The simulation models of the symbols of a schematic, as their fields describe them. */
class SymbolModels(private val texts: SchematicTexts, private val libraries: ModelLibraries) {
    private val symbols = texts.symbols

    /**
     * The model of one symbol. Each thing wrong with it gives a line of [problems]. Text that is no known model is taken for
     * SPICE code. [pins] stands for the symbol's field `Sim.Pins` where it is not empty.
     */
    fun model(it: PlacedSymbol, problems: MutableList<String>, pins: String = ""): NamedModel =
        libraries.model(input(it, pins), allowsRaw = true, problems)

    private fun input(it: PlacedSymbol, pins: String): ModelInput {
        val fields = LinkedHashMap<String, String>()
        for (field in it.symbol.fields) {
            when {
                field.kind == FieldKind.REFERENCE -> fields[ModelField.REFERENCE] = symbols.reference(it, withUnit = false)
                field.kind == FieldKind.VALUE -> fields[ModelField.VALUE] = shown(it, field)
                field.name == ModelField.PINS && pins.isNotEmpty() -> fields[field.name] = pins
                field.name.startsWith(ModelField.PREFIX) -> fields[field.name] = text(it, field.name)
            }
        }
        val drawn = symbols.drawn(it)
        val own = drawn?.items(it.unit, it.symbol.bodyStyle).orEmpty().filterIsInstance<LibraryPin>()
        val all = drawn?.pins.orEmpty().map { pin -> pin.number }
        return ModelInput(
            it.prefix,
            fields,
            own.map { pin -> pin.number }.sorted(),
            all.sortedWith { a, b -> compareNatural(a, b, ignoreCase = true) },
        )
    }

    /** What the field [name] of the symbol shows; empty where it has none. */
    fun text(it: PlacedSymbol, name: String): String = it.symbol.fields.named(name)?.let { field -> shown(it, field) }.orEmpty()

    private fun shown(it: PlacedSymbol, field: Field) = texts.shown(TextOwner.OfSymbol(it), field)
}
