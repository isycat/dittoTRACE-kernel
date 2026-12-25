package dittotrace.schematic

import dittotrace.drawing.FontSource
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.model.referencePrefix

/** A symbol on one of the sheets that show it. */
data class PlacedSymbol(val place: SheetPlace, val symbol: Symbol) {
    val instance: SymbolInstance? get() = symbol.instance(place.path)
    val unit: Int get() = instance?.unit ?: symbol.unit

    /** What the symbol is called here, without its unit and without what the sheet adds. */
    val baseReference: String get() = instance?.reference.orEmpty()
        .ifEmpty { symbol.field(FieldKind.REFERENCE)?.text.orEmpty() }
        .ifEmpty { "$DEFAULT_PREFIX?" }

    val isNumbered: Boolean get() = instance?.reference.orEmpty().let { it.isNotEmpty() && !it.endsWith('?') }

    val prefix: String get() = referencePrefix(baseReference).ifEmpty { DEFAULT_PREFIX }

    private companion object {
        const val DEFAULT_PREFIX = "U"
    }
}

/**
 * What the symbols of a [schematic] are on each of its sheets: their references and units, and what a [variant] of the design
 * makes of them. An empty variant is the design itself.
 */
class PlacedSymbols(val schematic: Schematic, val variant: String = "", val fonts: FontSource = FontSource.NONE) {
    /** All symbols, sheet by sheet. */
    val all: List<PlacedSymbol> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val symbols = HashMap<String, List<Symbol>>()
        schematic.hierarchy.places.flatMap { place ->
            val onSheet = place.file?.let { file ->
                symbols.getOrPut(file) { schematic.files[file]?.items?.items.orEmpty().filterIsInstance<Symbol>() }
            }
            onSheet.orEmpty().map { PlacedSymbol(place, it) }
        }
    }

    internal val hasSuffixes get() = schematic.settings.usesReferenceSuffixes && schematic.hierarchy.hasReferenceSuffixes

    internal val packages by lazy(LazyThreadSafetyMode.PUBLICATION) { PackageSuffixes(schematic, all) }

    fun drawn(it: PlacedSymbol): LibrarySymbol? = schematic.fileAt(it.place)?.librarySymbol(it.symbol)

    /** The symbol that the variant puts in the place of the drawn one, if it does and if that symbol fits. */
    fun substitute(it: PlacedSymbol): LibrarySymbol? {
        val id = variantOf(it)?.symbol ?: return null
        if (id == it.symbol.source) return null
        val other = schematic.fileAt(it.place)?.symbols?.get(id.toString()) ?: return null
        return other.takeIf { _ -> drawn(it)?.mismatchesWith(other)?.isEmpty() != false }
    }

    /** What the symbol is left out of, itself or with one of the sheets it is on. */
    fun attributes(it: PlacedSymbol): Attributes = ownAttributes(it) + attributes(it.place)

    /** What a sheet is left out of, with those it is on. */
    fun attributes(place: SheetPlace): Attributes = place.upward.fold(Attributes.NONE) { sum, up ->
        val sheet = up.sheet ?: return@fold sum
        sum + (sheetVariant(up)?.attributes ?: sheet.attributes)
    }

    internal fun sheetVariant(place: SheetPlace): Variant? {
        val parent = place.parent ?: return null
        return if (variant.isEmpty()) null else place.sheet?.instance(parent.path)?.variants?.get(variant)
    }

    /** The text of [field] as it is stored, or as the variant has it. */
    fun text(it: PlacedSymbol, field: Field): String {
        if (field.kind == FieldKind.REFERENCE) return reference(it)
        val varied = variantOf(it) ?: return field.text
        return varied.fields[field.name] ?: substitute(it)?.fields?.named(field.name)?.text?.takeIf { text -> text.isNotEmpty() }
            ?: field.text
    }

    /** What a [unit] of the symbol is called, as `B` in `U1B`. */
    fun unitName(it: PlacedSymbol, unit: Int, withSeparator: Boolean = true): String {
        val separator = if (withSeparator) schematic.settings.unitSeparator else ""
        drawn(it)?.unitNames?.get(unit)?.let { name -> return separator + name }
        return if (unit < 1) "" else separator + unitName(unit, schematic.settings.firstUnit)
    }

    /** The full reference: `U1B` for a symbol of many units, or `U1` where it is asked for without one. */
    fun reference(it: PlacedSymbol, withUnit: Boolean = true): String {
        val hasUnits = (drawn(it)?.unitCount ?: 1) > 1
        val base = it.baseReference
        if (it.instance == null) return base
        val text = if (withUnit && hasUnits) base + unitName(it, it.unit) else base
        return text + when {
            base.endsWith('?') || !hasSuffixes -> ""
            withUnit || !hasUnits -> it.place.referenceSuffix
            else -> packages.shared(it) ?: it.place.referenceSuffix
        }
    }

    /** The reference that another [unit] of the same part has. */
    fun unitReference(it: PlacedSymbol, unit: Int): String {
        val base = it.baseReference
        val text = base + unitName(it, unit, withSeparator = false)
        return text + when {
            it.instance == null || base.endsWith('?') || !hasSuffixes -> ""
            unit == it.unit -> it.place.referenceSuffix
            else -> packages.ofUnit(it, unit) ?: packages.shared(it) ?: it.place.referenceSuffix
        }
    }

    companion object {
        /** The name of [unit] where they are counted from [first]: a digit counts 1, 2, 3, and a letter A to Z, AA and on. */
        fun unitName(unit: Int, first: Char = 'A'): String {
            if (first in '0'..'9') return unit.toString()
            var rest = unit
            var name = ""
            do {
                val letter = (rest - 1) % LETTERS
                name = (first + letter) + name
                rest = (rest - letter) / LETTERS
            } while (rest > 0)
            return name
        }

        /** The unit whose [unitName] in letters is [name], 0 where there is no name. */
        fun unitNumber(name: String, first: Char = 'A'): Int = name.fold(0) { sum, c -> sum * LETTERS + (c - first) + 1 }

        private const val LETTERS = 26
    }
}

/**
 * The suffixes of parts whose units are on sheets that give different ones. Such a part has the lowest of them, as long as no
 * unit is there twice.
 */
internal class PackageSuffixes(schematic: Schematic, symbols: List<PlacedSymbol>) {
    private data class Part(val reference: String, val source: String)

    private val shared = HashMap<Pair<Uuid, UuidPath>, String>()
    private val units = HashMap<Part, Map<Int, String>>()

    val split = HashSet<Uuid>()

    init {
        val parts = LinkedHashMap<Part, MutableList<PlacedSymbol>>()
        val firstUnit = HashMap<Uuid, Int>()
        for (it in symbols) {
            val instance = it.instance ?: continue
            if ((schematic.fileAt(it.place)?.librarySymbol(it.symbol)?.unitCount ?: 1) < 2) continue
            if (firstUnit.getOrPut(it.symbol.id) { instance.unit } != instance.unit) split += it.symbol.id
            if (it.isNumbered) parts.getOrPut(partOf(it)) { mutableListOf() } += it
        }
        for ((part, members) in parts) {
            if (members.distinctBy { it.unit }.size < members.size) continue
            val lowest = members.minOf { it.place.referenceSuffix }
            val others = members.filter { it.place.referenceSuffix != lowest }
            for (it in others) shared[it.symbol.id to it.place.path] = lowest
            if (others.isNotEmpty()) units[part] = members.associate { it.unit to it.place.referenceSuffix }
        }
    }

    private fun partOf(it: PlacedSymbol) = Part(it.baseReference, it.symbol.source.toString())

    fun shared(it: PlacedSymbol): String? = shared[it.symbol.id to it.place.path]

    fun ofUnit(it: PlacedSymbol, unit: Int): String? = units[partOf(it)]?.get(unit)
}

fun PlacedSymbols.variantOf(it: PlacedSymbol): Variant? = if (variant.isEmpty()) null else it.instance?.variants?.get(variant)

/** What the symbol itself is left out of. */
fun PlacedSymbols.ownAttributes(it: PlacedSymbol): Attributes = variantOf(it)?.attributes ?: it.symbol.attributes

/** The suffix of a part's reference, which its units share where they are on sheets of different suffixes. */
fun PlacedSymbols.partSuffix(it: PlacedSymbol): String = if (hasSuffixes) packages.shared(it) ?: it.place.referenceSuffix else ""

/** Whether the copies of the symbol on different sheets are different units of its part. */
fun PlacedSymbols.hasDifferentUnits(symbol: Symbol): Boolean = symbol.id in packages.split
