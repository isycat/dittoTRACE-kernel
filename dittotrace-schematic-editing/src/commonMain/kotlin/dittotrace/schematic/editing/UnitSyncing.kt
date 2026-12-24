package dittotrace.schematic.editing

import dittotrace.model.Command
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Schematic
import dittotrace.schematic.Symbol
import dittotrace.schematic.fixedFirst
import dittotrace.schematic.like
import dittotrace.schematic.mapItems

/** What the units of a part have in common, and get from one of them. */
enum class SharedByUnits { VALUE, FIELDS, ATTRIBUTES, ALTERNATES, PIN_MAP }

/** The other units of the part that [placed] is one of. */
fun PlacedSymbols.otherUnits(placed: PlacedSymbol): List<PlacedSymbol> {
    if ((drawn(placed)?.unitCount ?: 1) < 2 || placed.baseReference.isEmpty() || placed.baseReference.endsWith('?')) return emptyList()
    val reference = reference(placed, withUnit = false)
    return all.filter {
        it.symbol.source == placed.symbol.source && it.unit != placed.unit && drawn(it)?.isPower != true &&
            reference(it, withUnit = false) == reference
    }
}

/** The units of the part of [placed] that no sheet shows yet. Symbols without a number are one part if they are drawn as the same symbol. */
fun PlacedSymbols.unplacedUnits(placed: PlacedSymbol): List<Int> {
    val reference = reference(placed, withUnit = false)
    val used = all.filter { it.symbol.source == placed.symbol.source && reference(it, withUnit = false) == reference }
    return (1..(drawn(placed)?.unitCount ?: 1)) - used.mapTo(HashSet()) { it.unit }
}

/** Gives the other units of a part what the [symbol] on the sheet at [place] has, in the design itself or in [variant] alone. */
data class SyncUnits(
    val place: UuidPath,
    val symbol: Uuid,
    val variant: String = "",
    val shared: Set<SharedByUnits> = SharedByUnits.entries.toSet(),
) : Command<Schematic> {
    override val name get() = "Sync Units"

    override fun applyTo(design: Schematic): Outcome<Schematic> {
        if (variant.isNotEmpty() && variant !in design.settings.variants) return Outcome.Refused("There is no variant $variant")
        val symbols = PlacedSymbols(design, variant)
        val source = symbols.all.find { it.symbol.id == symbol && it.place.path == place }
            ?: return Outcome.Refused("The symbol is not on the sheet")
        val others = symbols.otherUnits(source).groupBy { it.place.file.orEmpty() }
        val files = others.mapValues { (path, units) ->
            val byId = units.groupBy { it.symbol.id }
            design.files.getValue(path).mapItems { item ->
                val own = if (item is Symbol) byId[item.id] else null
                own?.fold(item as Symbol) { unit, at -> symbols.synced(unit, at.place.path, source) }?.takeIf { it != item } ?: item
            }
        }
        return Outcome.Done(
            if (files.all { (path, file) ->
                    file === design.files[path]
                }
            ) {
                design
            } else {
                design.withFiles(design.files + files)
            },
        )
    }

    private fun PlacedSymbols.synced(unit: Symbol, at: UuidPath, source: PlacedSymbol): Symbol {
        val fields = if (SharedByUnits.FIELDS in shared) unit.fieldsLike(source.symbol) else unit.fields
        val alternates = source.symbol.pins.associate { it.number to it.alternate }
        val pins = if (SharedByUnits.ALTERNATES in shared) {
            unit.pins.map { it.copy(alternate = alternates[it.number] ?: it.alternate) }
        } else {
            unit.pins
        }
        val same = unit.copy(fields = fields, pins = pins)
        return if (variant.isEmpty()) same.like(source.symbol) else same.varied(at, texts(source), source)
    }

    private fun sharesText(field: Field) = when (field.kind) {
        FieldKind.REFERENCE -> false
        FieldKind.VALUE -> SharedByUnits.VALUE in shared
        else -> SharedByUnits.FIELDS in shared
    }

    /** The fields of this unit, with those that [source] has besides, and without those it does not have. */
    private fun Symbol.fieldsLike(source: Symbol): List<Field> {
        val added = source.fields.filter { fields.like(it) == null }.map { it.copy(at = it.at - source.at + at) }
        return (fields.filter { it.kind != FieldKind.USER || source.fields.like(it) != null } + added).fixedFirst()
    }

    private fun Symbol.like(source: Symbol) = copy(
        attributes = if (SharedByUnits.ATTRIBUTES in shared) {
            source.attributes.copy(isExcludedFromSimulation = attributes.isExcludedFromSimulation)
        } else {
            attributes
        },
        fields = fields.map { field ->
            if (sharesText(field)) source.fields.like(field)?.let { field.withText(it.text) } ?: field else field
        },
        pinMap = if (SharedByUnits.PIN_MAP in shared) source.pinMap else pinMap,
    )

    private fun PlacedSymbols.texts(source: PlacedSymbol) =
        source.symbol.fields.filter(::sharesText).associate { it.name to text(source, it) }

    private fun Symbol.varied(at: UuidPath, texts: Map<String, String>, source: PlacedSymbol): Symbol {
        val own = variant(at, variant)
        val other = source.symbol.variant(source.place.path, variant)
        val plain = fields.associate { it.name to it.text }
        val attributes = other.attributes.copy(isExcludedFromSimulation = own.attributes.isExcludedFromSimulation)
        val content = own.copy(
            attributes = if (SharedByUnits.ATTRIBUTES in shared) attributes else own.attributes,
            fields = own.fields - texts.keys + texts.filter { (name, text) -> plain[name] != text },
            pinMap = if (SharedByUnits.PIN_MAP in shared) other.pinMap else own.pinMap,
        )
        return withVariant(at, variant, content)
    }
}
