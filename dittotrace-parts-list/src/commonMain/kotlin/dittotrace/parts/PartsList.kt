package dittotrace.parts

import dittotrace.model.SuffixedReference
import dittotrace.model.compareNatural
import dittotrace.model.compareValues
import dittotrace.model.listReferences
import dittotrace.model.referencePrefix
import dittotrace.schematic.Attributes
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.RuleAreas
import dittotrace.schematic.SchematicTexts
import dittotrace.schematic.TextOwner
import dittotrace.schematic.named
import dittotrace.schematic.partSuffix

/** A line of a parts list, for one part or for several that are the same. */
class PartsLine internal constructor(internal val units: List<PartUnit>, private val list: PartsList) {
    /** The references of the parts, in their order. */
    val references: List<String> get() = parts.map { it.reference.toString() }

    /** The parts by one of their units each. */
    internal val parts: List<PartUnit> = units.fold(ArrayList()) { parts, unit ->
        if (parts.isEmpty() || !unit.isSamePartAs(parts.last())) parts += unit
        parts
    }

    val quantity: Int get() = parts.size

    /** What the line says in the column called [name]. Parts that differ there have all their texts, with commas between. */
    fun text(name: String, format: PartsTextFormat = PartsTextFormat.COMMAS): String = when (name) {
        PartsColumn.REFERENCE -> listReferences(parts.map { it.reference }, format.referenceMark, format.rangeMark)
        PartsColumn.QUANTITY -> quantity.toString()
        PartsColumn.ITEM_NUMBER -> (list.lines.indexOf(this) + 1).toString()
        else -> texts(name).joinToString(",")
    }

    /** The different texts that the parts of this line have in the column called [name]. */
    fun texts(name: String): List<String> = units.map { it.text(name) }.filter { it.isNotEmpty() }.distinct().sorted()

    /** What the line is sorted by. Parts that differ have no value of their own. */
    internal fun sortText(name: String): String = when (name) {
        PartsColumn.QUANTITY -> quantity.toString()
        PartsColumn.ITEM_NUMBER -> ""
        else -> units.map { it.text(name) }.distinct().singleOrNull()?.trim() ?: DIFFERENT
    }

    private companion object {
        const val DIFFERENT = "<...>"
    }
}

/** A symbol as a unit of a part, with its texts as they are needed. */
internal class PartUnit(val symbol: PlacedSymbol, private val source: PartsSource, private val columns: Map<String, PartsColumn>) {
    val reference: SuffixedReference = source.symbols.run {
        SuffixedReference(symbol.baseReference, if (symbol.baseReference.endsWith('?')) "" else partSuffix(symbol))
    }

    /** The reference with the name of the unit, as `U1B`. */
    val fullReference: String get() = source.symbols.reference(symbol)
    val attributes: Attributes get() = source.areas.attributes(symbol)
    private val texts = HashMap<String, String>()

    /** Whether both are units of one part. Those without numbers cannot be told, so each is a part. */
    fun isSamePartAs(other: PartUnit): Boolean = !reference.reference.endsWith('?') && reference == other.reference

    fun text(column: String): String = texts.getOrPut(column) { attributeText(column) ?: columnText(column) }

    private fun columnText(name: String): String {
        val column = columns[name] ?: return fieldText(name)
        val names = listOf(name) + column.otherNames
        val text = names.firstNotNullOfOrNull { fieldText(it).ifEmpty { null } }.orEmpty()
        return if (column.isWithoutLibrary) text.substringAfter(':') else text
    }

    private fun fieldText(name: String): String {
        val owner = TextOwner.OfSymbol(symbol)
        val field = symbol.symbol.fields.named(name)
        return when {
            field != null -> if (field.isPrivate) "" else source.texts.shown(owner, field)
            VARIABLE.matches(name) -> source.texts.shown(name, owner)
            else -> ""
        }
    }

    /** Null where [column] is not about an attribute. */
    private fun attributeText(column: String): String? {
        val (isSet, text) = when (column) {
            PartsColumn.NOT_FITTED -> attributes.isNotFitted to "DNP"
            PartsColumn.NOT_ON_BOARD -> attributes.isExcludedFromBoard to "Excluded from board"
            PartsColumn.NOT_IN_PARTS -> attributes.isExcludedFromParts to "Excluded from BOM"
            PartsColumn.NOT_IN_POSITIONS -> attributes.isExcludedFromPositions to "Excluded from position files"
            PartsColumn.NOT_IN_SIMULATION -> attributes.isExcludedFromSimulation to "Excluded from simulation"
            else -> return null
        }
        return if (isSet) text else ""
    }

    private companion object {
        val VARIABLE = Regex("""\$\{[\w.]+(\([^(){}]+\))?\}|@\{.*\}""")
    }
}

/** What parts lists are made from: the symbols of one variant of a design and their [texts]. */
class PartsSource(internal val texts: SchematicTexts, internal val areas: RuleAreas = RuleAreas(texts)) {
    internal val symbols: PlacedSymbols = texts.symbols
}

/** The parts of a design, one line for each or for all that are the same. */
class PartsList(source: PartsSource, val options: PartsListOptions) {
    val lines: List<PartsLine>

    init {
        val filter = PartsFilter(options)
        val columns = options.columns.associateBy { it.name }
        val units = source.symbols.all.filter { source.symbols.drawn(it)?.isPower != true && !it.baseReference.startsWith('#') }
            .map { PartUnit(it, source, columns) }.filter { isWanted(it) && filter.lets(it) }
        val groups = Groups(options)
        units.forEach(groups::add)
        val sorted = groups.all.flatMap { group -> split(group.sortedWith(BY_REFERENCE)) }.map { PartsLine(it, this) }
        val name = options.columns.find { it.name == options.sortedBy }?.name ?: options.columns.firstOrNull()?.name
        val order = Comparator<PartsLine> { a, b ->
            val first = if (name == null || name == PartsColumn.REFERENCE) "" else a.sortText(name)
            val second = if (name == null || name == PartsColumn.REFERENCE) "" else b.sortText(name)
            val difference = if (first == second) 0 else compareValues(first, second)
            if (difference != 0) difference else BY_REFERENCE.compare(a.units.first(), b.units.first())
        }
        lines = sorted.sortedWith(if (options.isAscending) order else order.reversed())
    }

    /** [units] of the same parts in their order, no more parts together than may be on a line. */
    private fun split(units: List<PartUnit>): List<List<PartUnit>> {
        if (units.size <= options.mostOnLine) return listOf(units)
        val parts = ArrayList<MutableList<PartUnit>>()
        for (unit in units) {
            if (parts.lastOrNull()?.last()?.isSamePartAs(unit) ==
                true
            ) {
                parts.last() += unit
            } else {
                parts += mutableListOf(unit)
            }
        }
        return parts.chunked(options.mostOnLine) { it.flatten() }
    }

    private fun isWanted(unit: PartUnit): Boolean {
        val attributes = unit.attributes
        return !(options.withoutUnfitted && attributes.isNotFitted) && (options.withExcluded || !attributes.isExcludedFromParts)
    }

    /** The titles of the columns that are shown. */
    val titles: List<String> get() = shown.map { it.title }

    /** What each line says in the columns that are shown. */
    fun rows(format: PartsTextFormat = PartsTextFormat.COMMAS): List<List<String>> =
        lines.map { line -> shown.map { line.text(it.name, format) } }

    internal val shown get() = options.columns.filter { it.isShown }

    /** The list as a text file, by default as CSV with commas. */
    fun text(format: PartsTextFormat = PartsTextFormat.COMMAS): String {
        if (shown.isEmpty()) return ""
        fun written(text: String): String {
            val inLine = if (format.keepsLineBreaks) text else text.replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ')
            val plain = if (format.keepsTabs) inLine else inLine.replace('\t', ' ')
            val quote = format.quote
            return if (quote.isEmpty()) plain else quote + plain.replace(quote, quote + quote) + quote
        }
        return (listOf(titles) + rows(format)).joinToString("", prefix = if (format.hasByteOrderMark) "\uFEFF" else "") { row ->
            row.joinToString(format.columnMark, postfix = "\n", transform = ::written)
        }
    }

    private companion object {
        val BY_REFERENCE = Comparator<PartUnit> { a, b ->
            compareNatural(a.reference.reference, b.reference.reference, ignoreCase = true)
        }.thenBy { it.reference.suffix }
    }
}

/** Puts the units of a part together, and parts that are alike. */
private class Groups(private val options: PartsListOptions) {
    val all = ArrayList<MutableList<PartUnit>>()
    private val grouping = options.columns.filter { it.isGrouping }

    // Lines by what their first unit is: later ones do not speak for a line.
    private val byPart = HashMap<SuffixedReference, Int>()
    private val byTexts = HashMap<List<String>, Int>()

    fun add(unit: PartUnit) {
        val part = unit.reference.takeIf { !it.reference.endsWith('?') }
        val telling = options.tellingColumn?.let(unit::text).orEmpty()
        val texts = when {
            !options.isGrouped -> null
            telling.isNotEmpty() -> listOf(telling)
            grouping.isEmpty() -> null
            // One text more than a telling column alone, so that the two are never mistaken for each other.
            else -> listOf("") + grouping.map { likeness(unit, it.name) }
        }
        val place = listOfNotNull(part?.let(byPart::get), texts?.let(byTexts::get)).minOrNull()
        if (place != null) {
            all[place] += unit
            return
        }
        if (part != null) byPart.getOrPut(part) { all.size }
        if (texts != null) byTexts.getOrPut(texts) { all.size }
        all += mutableListOf(unit)
    }

    /** What units have to have in common in a column. Of references, that is only their letters. */
    private fun likeness(unit: PartUnit, column: String): String =
        if (column == PartsColumn.REFERENCE) referencePrefix(unit.reference.reference) else unit.text(column)
}

/** Finds the units that a filter lets through, whichever way its text is meant. */
private class PartsFilter(private val options: PartsListOptions) {
    private val text = options.filter.lowercase()
    private val withWildcards = text.map { sign ->
        when (sign) {
            '*' -> ".*"
            '?' -> "."
            else -> Regex.escape(sign.toString())
        }
    }.joinToString("")

    /** Expressions have to say that they are some, by slashes around them or by the signs for the start and the end. */
    private val expression = when {
        text.startsWith('^') && text.endsWith('$') -> text
        text.startsWith('/') -> text.removePrefix("/").removeSuffix("/")
        else -> null
    }
    private val expressions = listOfNotNull(withWildcards, expression).mapNotNull { runCatching { Regex(it) }.getOrNull() }

    fun lets(unit: PartUnit): Boolean = text.isEmpty() || when (options.filterScope) {
        PartsListOptions.FilterScope.REFERENCE -> fits(unit.fullReference)
        PartsListOptions.FilterScope.SHOWN_COLUMNS -> options.columns.any { it.isShown && fits(textOf(unit, it.name)) }
        PartsListOptions.FilterScope.ALL_COLUMNS -> options.columns.any { fits(textOf(unit, it.name)) }
    }

    private fun textOf(unit: PartUnit, column: String) =
        if (column == PartsColumn.REFERENCE) unit.reference.toString() else unit.text(column)

    private fun fits(value: String): Boolean = value.lowercase().let { low -> text in low || expressions.any { it.containsMatchIn(low) } }
}
