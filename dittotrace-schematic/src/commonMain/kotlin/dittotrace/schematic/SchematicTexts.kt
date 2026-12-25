package dittotrace.schematic

import dittotrace.drawing.FontSource
import dittotrace.drawing.TitleBlock
import dittotrace.drawing.TitleVariables
import dittotrace.expressions.CellVariables
import dittotrace.expressions.Evaluator
import dittotrace.expressions.Surroundings
import dittotrace.expressions.TextUse
import dittotrace.expressions.VariableSource
import dittotrace.expressions.VariableText
import dittotrace.model.EscapeFor
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.model.escaped
import dittotrace.model.unescaped
import dittotrace.nets.NetClass

/** The net that something is on. [shortName] leaves out the sheet. */
data class NetName(val name: String, val shortName: String, val netClass: String)

/** Answers about nets and about results of a simulation, for texts and for how wires look. Null is no answer. */
interface NetFacts {
    fun netOfPin(place: SheetPlace, symbol: Uuid, number: String): NetName?

    fun netOfLabel(place: SheetPlace, label: Uuid): NetName?

    /** What holds for the net of a wire, junction, label or the like. */
    fun classOf(place: SheetPlace, item: Uuid): NetClass? = null

    /** The voltage of the label's net, with [digits] after the point, in the unit of [range]. */
    fun voltage(place: SheetPlace, label: Uuid, digits: Int, range: String): String? = null

    /** The current into [pin] of the symbol, or into the symbol where that is empty, or its power where it is `power`. */
    fun current(place: SheetPlace, symbol: Uuid, pin: String, digits: Int, range: String): String? = null
}

/** What a text is part of, which decides what the variables in it stand for. */
sealed interface TextOwner {
    val place: SheetPlace

    data class OfSymbol(val symbol: PlacedSymbol) : TextOwner {
        override val place: SheetPlace get() = symbol.place
    }

    data class OfLabel(override val place: SheetPlace, val label: Label) : TextOwner

    /** A pin on the sheet that [place] is the inside of. */
    data class OfSheetPin(override val place: SheetPlace, val pin: SheetPin) : TextOwner

    data class OfCell(override val place: SheetPlace, val table: TextTable, val row: Int, val column: Int) : TextOwner

    /** Anything else on a sheet, and the fields of the sheet itself. */
    data class OfSheet(override val place: SheetPlace) : TextOwner
}

/**
 * The texts of a schematic as they read, with their variables filled in. Without [nets] the variables that ask for a net are
 * empty, as they must be while nets are still worked out from the texts.
 */
class SchematicTexts(val symbols: PlacedSymbols, private val surroundings: Surroundings, private val nets: NetFacts? = null) {
    val fonts: FontSource get() = symbols.fonts
    private val schematic = symbols.schematic
    private val settings = schematic.settings
    private val evaluator = Evaluator(surroundings)
    private val projectTexts = VariableText(evaluator, settings.variables::get)
    private val titles = TitleVariables(projectTexts, surroundings)
    private val fieldNames = settings.fieldNames.flatMapTo(HashSet()) { listOf(it, it.uppercase()) }

    private val byId by lazy(LazyThreadSafetyMode.PUBLICATION) {
        HashMap<Uuid, PlacedSymbol>().also { map -> symbols.all.forEach { map.getOrPut(it.symbol.id) { it } } }
    }

    private val byReference by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val map = HashMap<String, PlacedSymbol>()
        val named = symbols.all.filter {
            symbols.drawn(it) != null
        }.map { it to symbols.reference(it, withUnit = false) }.filter { !it.second.startsWith("#") }
        for ((symbol, _) in named) map.getOrPut(symbols.reference(symbol)) { symbol }
        for ((symbol, base) in named) map.getOrPut(base) { symbol }
        map
    }

    /** The places of global labels by their text, in the order of the pages. */
    private val pagesOf: Map<String, List<SheetPlace>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val places = LinkedHashMap<String, MutableList<SheetPlace>>()
        for (place in schematic.hierarchy.places) {
            schematic.fileAt(place)?.items?.forEach { _, item ->
                if (item !is Label || item.kind != Label.Kind.GLOBAL || "INTERSHEET_REFS" in item.text) return@forEach
                val list = places.getOrPut(shown(item.text, TextOwner.OfLabel(place, item))) { mutableListOf() }
                if (list.lastOrNull() !== place) list += place
            }
        }
        places
    }

    /** The [text] of something on a sheet, as it is shown or, for [TextUse.CHECKED], as rule checks see it. */
    fun shown(text: String, owner: TextOwner, use: TextUse = TextUse.SHOWN): String = read(resolved(unescaped(text), owner, use, 0), use)

    fun shown(owner: TextOwner.OfSymbol, field: Field, use: TextUse = TextUse.SHOWN): String =
        read(fieldText(owner.symbol, field, use, 0), use)

    fun shown(place: SheetPlace, field: Field): String = VariableText.withoutMarks(sheetField(place, field, 0))

    /** The [text] that every symbol on the sheet of [place] has that is drawn as [symbol]. */
    fun shownOn(symbol: LibrarySymbol, text: String, place: SheetPlace, use: TextUse = TextUse.SHOWN): String {
        val source = VariableSource { libraryVariable(symbol, it, 1) ?: sheetVariable(it, place, 1) }
        return read(VariableText(evaluator, source).resolved(unescaped(text), use), use)
    }

    /** The [text] of a drawing sheet about the page of [place], where [program] names what draws it. */
    fun onFrame(text: String, place: SheetPlace, program: String, use: TextUse = TextUse.SHOWN): String {
        val source = VariableSource { name ->
            when (name) {
                "KICAD_VERSION" -> program
                "PAPER" -> schematic.fileAt(place)?.paper?.size?.label.orEmpty()
                "LAYER" -> ""
                "FILENAME" -> place.file.orEmpty().substringAfterLast('/')
                "FILEPATH" -> place.file.orEmpty()
                "SHEETNAME" -> place.name
                else -> variable(name, TextOwner.OfSheet(place))
            }
        }
        return read(VariableText(evaluator, source).resolved(text, use), use)
    }

    /** [text] with only the project's own variables filled in, as those of a title block are. */
    fun ofProject(text: String): String = projectTexts.expanded(text)

    /** Rule checks see the backslash that keeps a variable from being filled in, so they do not take it for one without a value. */
    private fun read(filled: String, use: TextUse) = VariableText.withoutMarks(filled, withBackslash = use == TextUse.CHECKED)

    /** The names of the sheets down to [place], after a slash each. With [forNet] they are written as in the names of nets. */
    fun pathName(place: SheetPlace, forNet: Boolean = false): String {
        val names = place.upward.toList().asReversed().mapNotNull { up ->
            when {
                up.sheet != null -> up.sheet.fields.find(FieldKind.SHEET_NAME)?.let { shown(up, it) }.orEmpty()
                schematic.tops.size > 1 -> up.name
                else -> null
            }
        }
        return names.joinToString("", prefix = "/") { (if (forNet) escaped(it, EscapeFor.NET_NAME) else it) + "/" }
    }

    private fun resolved(text: String, owner: TextOwner, use: TextUse, depth: Int): String {
        if (depth >= DEEPEST || !VariableText.hasVariables(text)) return text
        return VariableText(evaluator, VariableSource { variable(it, owner, depth + 1) }).resolved(text, use)
    }

    private fun fieldText(it: PlacedSymbol, field: Field, use: TextUse, depth: Int): String {
        val text = unescaped(symbols.text(it, field))
        if (depth >= DEEPEST || !VariableText.hasVariables(text)) return text
        val source = VariableSource { name -> property(name, field.properties) { null } ?: symbolVariable(name, it, depth + 1) }
        return VariableText(evaluator, source).resolved(text, use)
    }

    private fun sheetField(place: SheetPlace, field: Field, depth: Int): String {
        val varied = if (field.kind == FieldKind.REFERENCE_SUFFIX) null else symbols.sheetVariant(place)?.fields?.get(field.name)
        return resolved(unescaped(varied ?: field.text), TextOwner.OfSheet(place), TextUse.SHOWN, depth)
    }

    /** What the variable [name] stands for in a text of [owner]; null where it stands for nothing. */
    fun variable(name: String, owner: TextOwner, depth: Int = 0): String? = when (owner) {
        is TextOwner.OfSymbol -> symbolVariable(name, owner.symbol, depth)
        is TextOwner.OfLabel -> labelVariable(name, owner, depth)
        is TextOwner.OfSheetPin -> pinVariable(name, owner, depth)
        is TextOwner.OfCell -> cellVariable(name, owner, depth) ?: sheetVariable(name, owner.place, depth)
        is TextOwner.OfSheet -> sheetVariable(name, owner.place, depth)
    }

    private fun cellVariable(name: String, owner: TextOwner.OfCell, depth: Int): String? {
        val table = owner.table
        return CellVariables(owner.row, owner.column, table.rowCount, table.columnCount) { row, column ->
            val text = unescaped(table.cell(row, column).box.content.text)
            val other = owner.copy(row = row, column = column)
            if (depth >= DEEPEST) "<Circular reference>" else resolved(text, other, TextUse.SHOWN, depth)
        }.textOf(name)
    }

    private fun symbolVariable(name: String, it: PlacedSymbol, depth: Int): String? {
        val current = operatingPoint(name) { pin, digits, range ->
            nets?.current(it.place, it.symbol.id, pin, digits, range.ifEmpty { if (pin == "power") "~W" else "~A" })
        }
        val field = it.symbol.fields.find { field -> (field.kind.fixedName ?: field.name).equals(name, ignoreCase = true) }
        return when {
            current != null -> current
            ':' in name -> elsewhere(name, depth)
            field != null -> {
                val isOwnName = field.text.replace(" ", "").equals("\${$name}", ignoreCase = true)
                if (isOwnName) name else fieldText(it, field, TextUse.SHOWN, depth)
            }
            name in SIMULATION_FIELDS || name in fieldNames -> ""
            else -> aboutSymbol(name, it, depth) ?: attribute(name, symbols.attributes(it)) ?: aboutPin(name, it)
                ?: property(name, it.symbol.properties) { symbolProperty(it, name) } ?: sheetVariable(name, it.place, depth)
        }
    }

    private fun aboutSymbol(name: String, it: PlacedSymbol, depth: Int): String? {
        val library = symbols.substitute(it) ?: symbols.drawn(it)
        return when (name) {
            "FOOTPRINT_LIBRARY" -> footprint(it, depth).substringBefore(':')
            "FOOTPRINT_NAME" -> footprint(it, depth).split(':').getOrElse(1) { "" }
            "UNIT" -> symbols.unitName(it, it.unit)
            "SHORT_REFERENCE" -> symbols.reference(it, withUnit = false)
            "SYMBOL_LIBRARY" -> (library?.id ?: it.symbol.source).library
            "SYMBOL_NAME" -> (library?.id ?: it.symbol.source).name
            "SYMBOL_DESCRIPTION" -> library?.let { symbol ->
                libraryText(symbol, symbol.field(FieldKind.DESCRIPTION)?.text.orEmpty(), depth)
            }.orEmpty()
            "SYMBOL_KEYWORDS" -> library?.let { symbol -> libraryText(symbol, symbol.keywords, depth) }.orEmpty()
            "SYMBOL_IS_POWER" -> if (library?.isPower == true) "Power Symbol" else ""
            "SYMBOL_IS_LOCAL_POWER" -> if (library?.power == PowerScope.LOCAL) "Local Power Symbol" else ""
            else -> null
        }
    }

    private fun footprint(it: PlacedSymbol, depth: Int): String =
        it.symbol.field(FieldKind.FOOTPRINT)?.let { field -> fieldText(it, field, TextUse.SHOWN, depth) }.orEmpty()

    private fun libraryText(symbol: LibrarySymbol, text: String, depth: Int): String =
        if (depth >= DEEPEST) text else VariableText(evaluator, VariableSource { libraryVariable(symbol, it, depth + 1) }).resolved(text)

    /** What the variable [name] stands for in a text of a symbol that is still in its library. */
    fun libraryVariable(symbol: LibrarySymbol, name: String, depth: Int = 0): String? {
        val field = symbol.fields.find { (it.kind.fixedName ?: it.name).equals(name, ignoreCase = true) }
        if (field != null) return libraryText(symbol, field.text, depth)
        if (name in SIMULATION_FIELDS) return ""
        val footprint = symbol.field(FieldKind.FOOTPRINT)?.text.orEmpty()
        return when (name) {
            "FOOTPRINT_LIBRARY" -> footprint.substringBefore(':')
            "FOOTPRINT_NAME" -> footprint.split(':').getOrElse(1) { "" }
            "SYMBOL_LIBRARY" -> symbol.id.library
            "SYMBOL_NAME" -> symbol.name
            "SYMBOL_PARENT" -> symbol.parent.orEmpty()
            "SYMBOL_ROOT" -> symbol.parent ?: symbol.name
            "SYMBOL_DESCRIPTION" -> libraryText(symbol, symbol.field(FieldKind.DESCRIPTION)?.text.orEmpty(), depth)
            "SYMBOL_KEYWORDS" -> libraryText(symbol, symbol.keywords, depth)
            "SYMBOL_IS_POWER" -> if (symbol.isPower) "Power Symbol" else ""
            "SYMBOL_IS_LOCAL_POWER" -> if (symbol.power == PowerScope.LOCAL) "Local Power Symbol" else ""
            else -> attribute(name, symbol.attributes)
        }
    }

    /** Answers `NET_NAME(3)` and the like, which ask about a pin by its number. */
    private fun aboutPin(name: String, it: PlacedSymbol): String? {
        val question = name.substringBefore('(')
        if ('(' !in name || question !in PIN_QUESTIONS) return null
        val number = name.substringAfter('(').substringBeforeLast(')')
        val drawn = (symbols.substitute(it) ?: symbols.drawn(it))?.pins.orEmpty()
        val own = drawn.filter { pin -> pin.number == number && (pin.bodyStyle == 0 || pin.bodyStyle == it.symbol.bodyStyle) }
        val here = own.find { pin -> pin.unit == 0 || pin.unit == it.unit }
        val pin = here ?: own.firstOrNull() ?: drawn.find { pin -> pin.number == number } ?: return "<Unresolved: pin $number>"
        return aboutLibraryPin(question, it, pin) ?: aboutPlacedPin(question, if (here != null) it else unitOf(it, pin.unit), pin)
            ?: "<Unit ${symbols.unitName(it, pin.unit, withSeparator = false)} not placed>"
    }

    /** The answers that are the same wherever the unit with the [pin] is, null for other questions. */
    private fun aboutLibraryPin(question: String, it: PlacedSymbol, pin: LibraryPin): String? = when (question) {
        "REFERENCE" -> if (pin.unit != 0) symbols.unitReference(it, pin.unit) else symbols.reference(it, withUnit = false)
        "SHORT_REFERENCE" -> symbols.reference(it, withUnit = false)
        "UNIT" -> if (pin.unit != 0) symbols.unitName(it, pin.unit, withSeparator = false) else ""
        "PIN_BASE_NAME" -> pin.name
        "PIN_ALT_LIST" -> pin.alternates.keys.sorted().joinToString(", ")
        else -> null
    }

    /** The answers about the [pin] of the unit [owner], null where that is on no sheet. */
    private fun aboutPlacedPin(question: String, owner: PlacedSymbol?, pin: LibraryPin): String? {
        if (owner == null) return null
        val net = nets?.netOfPin(owner.place, owner.symbol.id, pin.number)
        return when {
            question == "PIN_NAME" ->
                owner.symbol.pins.find { placed -> placed.number == pin.number }?.alternate.orEmpty().ifEmpty { pin.name }
            net == null -> ""
            question == "NET_NAME" -> net.name
            question == "NET_CLASS" -> net.netClass
            else -> if (net.shortName.startsWith("unconnected", ignoreCase = true)) "NC" else net.shortName
        }
    }

    private fun unitOf(it: PlacedSymbol, unit: Int): PlacedSymbol? {
        val reference = symbols.reference(it, withUnit = false)
        return symbols.all.find { other -> other.unit == unit && symbols.reference(other, withUnit = false) == reference }
    }

    private fun symbolProperty(it: PlacedSymbol, name: String): String? {
        val own = symbols.ownAttributes(it)
        return when (name.removePrefix(PROPERTY).replace('_', ' ')) {
            "Reference" -> symbols.reference(it)
            "Value" -> it.symbol.field(FieldKind.VALUE)?.let { field -> symbols.text(it, field) }
            "Unit" -> it.unit.toString()
            "Exclude From Simulation" -> own.isExcludedFromSimulation.toString()
            "Exclude From Bill of Materials" -> own.isExcludedFromParts.toString()
            "Exclude From Board" -> own.isExcludedFromBoard.toString()
            "Exclude From Position Files" -> own.isExcludedFromPositions.toString()
            "Do not Populate" -> own.isNotFitted.toString()
            else -> fieldProperty(it.symbol.fields, name)
        }
    }

    private fun labelVariable(name: String, owner: TextOwner.OfLabel, depth: Int): String? {
        val (place, label) = owner
        val voltage = operatingPoint(name) { pin, digits, range ->
            if (pin.isEmpty()) nets?.voltage(place, label.id, digits, range.ifEmpty { "~V" }) else null
        }
        return when {
            voltage != null -> voltage
            ':' in name -> elsewhere(name, depth)
            name == "INTERSHEET_REFS" && label.kind == Label.Kind.GLOBAL -> pages(place, label)
            name == "CONNECTION_TYPE" && label.kind in SHAPED_LABELS -> typeName(label.shape)
            name == "SHORT_NET_NAME" -> nets?.netOfLabel(place, label.id)?.shortName.orEmpty()
            name == "NET_NAME" -> nets?.netOfLabel(place, label.id)?.name.orEmpty()
            name == "NET_CLASS" -> nets?.netOfLabel(place, label.id)?.netClass.orEmpty()
            else -> areaAttribute(name, place, label)
                ?: label.fields.named(name)?.let { resolved(unescaped(it.text), owner, TextUse.SHOWN, depth) }
                ?: sheetVariable(name, place, depth)
        }
    }

    /** What the rule areas that a directive label is on the edge of leave out, where [name] asks for that. */
    private fun areaAttribute(name: String, place: SheetPlace, label: Label): String? {
        if (label.kind != Label.Kind.DIRECTIVE || attribute(name, Attributes.NONE) == null) return null
        val areas = symbols.schematic.fileAt(place)?.items?.items.orEmpty().filter { it is RuleArea && it.hasOnEdge(label.at) }
        return attribute(name, areas.fold(Attributes.NONE) { sum, area -> sum + (area as RuleArea).attributes(place, symbols.variant) })
    }

    /** The numbers of the pages that have a global label of the same text. One that shows them in its own text has no answer. */
    private fun pages(place: SheetPlace, label: Label): String {
        val style = settings.pageReferences
        val known = if ("INTERSHEET_REFS" in label.text) null else pagesOf[shown(label.text, TextOwner.OfLabel(place, label))]
        val pages = known?.filter { style.hasOwnPage || it.path != place.path }?.map { it.page }
        val list = when {
            pages == null -> "?"
            style.isShort && pages.size > 2 -> "${pages.first()}..${pages.last()}"
            else -> pages.joinToString(",")
        }
        return style.prefix + list + style.suffix
    }

    private fun pinVariable(name: String, owner: TextOwner.OfSheetPin, depth: Int): String? {
        if (':' in name) return elsewhere(name, depth)
        val net = { nets?.let { facts -> owner.place.parent?.let { facts.netOfLabel(it, owner.pin.id) } } }
        return when (name) {
            "CONNECTION_TYPE" -> typeName(owner.pin.shape)
            "SHORT_NET_NAME" -> net()?.shortName.orEmpty()
            "NET_NAME" -> net()?.name.orEmpty()
            "NET_CLASS" -> net()?.netClass.orEmpty()
            else -> sheetVariable(name, owner.place, depth)
        }
    }

    private fun sheetVariable(name: String, place: SheetPlace, depth: Int): String? {
        if (':' in name) return elsewhere(name, depth)
        if (place.sheet == null) return topVariable(name, place)
        for (field in place.sheet.fields) {
            if (name == (field.kind.fixedName?.uppercase() ?: field.name)) return sheetField(place, field, depth)
        }
        val block = schematic.fileAt(place)?.titleBlock
        return block?.let { titles.textOf(name, it) } ?: aboutPlace(name, place) ?: attribute(name, symbols.attributes(place))
            ?: property(name, place.sheet.properties) { fieldProperty(place.sheet.fields, name) }
            ?: sheetVariable(name, checkNotNull(place.parent), depth)
    }

    private fun topVariable(name: String, place: SheetPlace): String? = aboutPlace(name, place) ?: when (name) {
        "SHEETNAME" -> place.name
        "SHEETFILE", "FILENAME" -> place.top.file.substringAfterLast('/')
        "FILEPATH" -> place.top.file
        "PROJECTNAME" -> settings.project
        "VARIANT", "VARIANTNAME" -> symbols.variant
        "VARIANT_DESC" -> settings.variants[symbols.variant].orEmpty()
        else -> null
    } ?: schematic.fileAt(place)?.titleBlock?.let { titles.textOf(name, it) } ?: attribute(name, Attributes.NONE)
        ?: settings.variables[name]

    private fun aboutPlace(name: String, place: SheetPlace): String? = when (name) {
        "#" -> place.page
        "##" -> schematic.hierarchy.places.size.toString()
        "SHEETPATH" -> pathName(place)
        else -> null
    }

    /** Answers `R1:VALUE`: what a variable stands for in the text of a symbol or a sheet, given by its reference, name or id. */
    private fun elsewhere(name: String, depth: Int): String {
        val target = name.substringBefore(':')
        val question = name.substringAfter(':')
        val steps = target.split('/').filter { it.isNotEmpty() }.map(Uuid::parse)
        val id = if (steps.isEmpty()) return "<Unknown reference: $target>" else steps.last()
        if (null in steps) return byName(target, question, depth)
        val on = if (steps.size > 1) schematic.hierarchy[UuidPath(steps.filterNotNull().dropLast(1))] else null
        val symbol = byId[id]
        val sheet = schematic.hierarchy.places.find { it.sheet?.id == id && (on == null || it.parent === on) }
        return when {
            symbol != null -> of(PlacedSymbol(on ?: symbol.place, symbol.symbol), question, depth)
            sheet != null -> of(sheet, question, depth)
            else -> byName(target, question, depth)
        }
    }

    private fun byName(target: String, question: String, depth: Int): String {
        byReference[target]?.let { return of(it, question, depth) }
        val places = schematic.hierarchy.places
        val place = places.find { it.name == target } ?: places.find { it.name.equals(target, ignoreCase = true) }
        return if (place != null) of(place, question, depth) else "<Unresolved: $target>"
    }

    private fun of(it: PlacedSymbol, question: String, depth: Int): String {
        val name = question.substringBefore(':')
        val inVariant = question.substringAfter(':', symbols.variant)
        val texts = if (inVariant == symbols.variant) this else SchematicTexts(PlacedSymbols(schematic, inVariant), surroundings, nets)
        if (depth < DEEPEST) texts.symbolVariable(name, it, depth)?.let { text -> return text }
        return "<Unresolved: ${symbols.reference(it, withUnit = false)}:$name>"
    }

    private fun of(place: SheetPlace, question: String, depth: Int): String =
        (if (depth < DEEPEST) sheetVariable(question, place, depth + 1) else null) ?: "<Unresolved: ${place.name}:$question>"

    /** Reads `OP`, `OP:pin`, `OP.3` and `OP:pin.3V`, and has [answer] give the result; null where [name] is none of these. */
    private inline fun operatingPoint(name: String, answer: (pin: String, digits: Int, range: String) -> String?): String? {
        val match = OPERATING_POINT.matchEntire(name) ?: return null
        if (nets == null) return ""
        val (pin, digits, range) = match.destructured
        return answer(pin.lowercase(), digits.toIntOrNull() ?: DIGITS_OF_RESULTS, range) ?: "?"
    }

    private companion object {
        const val DEEPEST = 6
        const val DIGITS_OF_RESULTS = 3
        const val PROPERTY = "PROPERTY."
        val OPERATING_POINT = Regex("OP(?::([^.]*))?(?:\\.([0-9])?([a-zA-Z]*))?")
        val SIMULATION_FIELDS = setOf("SIM.DEVICE", "SIM.TYPE", "SIM.PINS", "SIM.PARAMS", "SIM.LIBRARY", "SIM.NAME")
        val SHAPED_LABELS = setOf(Label.Kind.GLOBAL, Label.Kind.HIERARCHICAL)
        val PIN_QUESTIONS = setOf(
            "SHORT_NET_NAME",
            "NET_NAME",
            "NET_CLASS",
            "PIN_NAME",
            "PIN_BASE_NAME",
            "PIN_ALT_LIST",
            "REFERENCE",
            "SHORT_REFERENCE",
            "UNIT",
        )

        fun attribute(name: String, attributes: Attributes): String? = when (name) {
            "EXCLUDE_FROM_BOM" -> if (attributes.isExcludedFromParts) "Excluded from BOM" else ""
            "EXCLUDE_FROM_BOARD" -> if (attributes.isExcludedFromBoard) "Excluded from board" else ""
            "EXCLUDE_FROM_SIM" -> if (attributes.isExcludedFromSimulation) "Excluded from simulation" else ""
            "DNP" -> if (attributes.isNotFitted) "DNP" else ""
            else -> null
        }

        /** Answers `PROPERTY.name`, where a name with spaces can be written with underscores. */
        inline fun property(name: String, properties: Map<String, String>, known: () -> String?): String? {
            if (!name.startsWith(PROPERTY)) return null
            val wanted = name.removePrefix(PROPERTY)
            return properties[wanted] ?: properties[wanted.replace('_', ' ')] ?: known()
        }

        fun fieldProperty(fields: List<Field>, name: String): String? {
            val wanted = name.removePrefix(PROPERTY)
            return (fields.named(wanted) ?: fields.named(wanted.replace('_', ' ')))?.text
        }

        fun typeName(shape: LabelShape): String = when (shape) {
            LabelShape.INPUT -> "Input"
            LabelShape.OUTPUT -> "Output"
            LabelShape.BIDIRECTIONAL -> "Bidirectional"
            LabelShape.TRI_STATE -> "Tri-State"
            LabelShape.PASSIVE -> "Passive"
            else -> "???"
        }
    }
}
