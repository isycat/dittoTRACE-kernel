package dittotrace.schematic.checks

import dittotrace.geometry.Point
import dittotrace.model.unescaped
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Label
import dittotrace.schematic.PinType
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.Symbol
import dittotrace.schematic.TextOwner
import dittotrace.schematic.connectivity.Connectable
import dittotrace.schematic.connectivity.Connectable.Kind
import dittotrace.schematic.hasDifferentUnits

/** Checks labels and the pins of sheets against what is on the sheets above and below. */
internal fun SheetScope.checkHierarchy() {
    checkHierarchicalLabels()
    checkSheetPins()
}

private fun SheetScope.checkHierarchicalLabels() {
    val labels = wiring.items.filter { it.kind == Kind.HIERARCHICAL_LABEL }.groupBy(::nameOf)
    val parent = place.parent
    if (parent == null) {
        for ((name, all) in labels) {
            for (label in all) {
                val text = "Hierarchical label '${unescaped(name)}' in root sheet cannot be connected to non-existent parent sheet"
                findings.add(Violation(Check.PIN_NOT_CONNECTED, place.path, label.at, listOf(label.id), text, isOfOnePlace = false))
            }
        }
    } else if (labels.isNotEmpty()) {
        val pins = design.portNames(parent, Kind.SHEET_PIN) { it.item.id == place.sheet?.id }
        for ((name, all) in labels) {
            if (name in pins) continue
            val text = "Hierarchical label ${unescaped(name)} has no matching sheet pin in the parent sheet"
            report(Check.SHEET_PIN_MISMATCH, all[0], text = text)
        }
    }
}

private fun SheetScope.checkSheetPins() {
    for (i in wiring.items.indices) {
        val item = wiring.items[i]
        if (item.kind == Kind.SHEET_PIN && wiring.isAnyEndLoose(i)) report(Check.PIN_NOT_CONNECTED, item)
        if (item.kind == Kind.DIRECTIVE && wiring.isAnyEndLoose(i)) report(Check.LABEL_LOOSE, item, Placed.NONE)
    }
    for ((sheet, pins) in wiring.items.filter { it.kind == Kind.SHEET_PIN }.groupBy { it.item.id }) {
        val inside = design.schematic.hierarchy[place.path + sheet]?.let { design.portNames(it, Kind.HIERARCHICAL_LABEL) }.orEmpty()
        for ((name, all) in pins.groupBy(::nameOf)) {
            if (name in inside) continue
            val text = "Sheet pin ${unescaped(name)} has no matching hierarchical label inside the sheet"
            report(Check.SHEET_PIN_MISMATCH, all[0], text = text)
        }
    }
}

private fun Design.portNames(place: SheetPlace, kind: Kind, isWanted: (Connectable) -> Boolean = { true }): Set<String> {
    val names = HashSet<String>()
    val sheet = nets.sheet(place.path) ?: return names
    for (subnet in sheet.subnets) {
        val ports = subnet.members.filter { it.kind == kind && isWanted(it) }
        for (port in ports) subnet.claims.find { it.item.id == port.id }?.let { names += it.name }
    }
    return names
}

internal fun SheetScope.checkLabelTexts() {
    for (item in wiring.items) {
        val label = item.item as? Label ?: continue
        if (label.kind != Label.Kind.DIRECTIVE && label.content.text.isBlank()) report(Check.EMPTY_LABEL, item)
    }
}

internal fun SheetScope.checkSheetNames() {
    if (!findings.isOn(Check.DUPLICATE_SHEET_NAME)) return
    val sheets = file.items.items.filterIsInstance<Sheet>().sortedBy { it.id }
    val names = sheets.groupBy { sheet ->
        val name = sheet.fields.find { it.kind == FieldKind.SHEET_NAME }
        val inside = design.schematic.hierarchy[place.path + sheet.id]
        if (name == null || inside == null) name?.text.orEmpty().lowercase() else design.texts.shown(inside, name).lowercase()
    }
    for (same in names.values) {
        same.forEachIndexed { i, first ->
            for (second in same.drop(i + 1)) report(Check.DUPLICATE_SHEET_NAME, first.at, listOf(first.id, second.id), Placed.ALL)
        }
    }
}

/** Checks the names of fields, and that the classes that fields put nets in are there. */
internal fun SheetScope.checkFields() {
    val classes = design.schematic.settings.netClasses
    file.items.forEach { _, item ->
        val (fields, at) = when (item) {
            is Symbol -> item.fields to item.at
            is Sheet -> item.fields to item.at
            is Label -> item.fields to item.at
            else -> return@forEach
        }
        for (field in fields) {
            if (item !is Label && field.name != field.name.trim()) {
                val text = "Field name has leading or trailing whitespace: '${field.name}'"
                report(Check.FIELD_NAME_SPACE, field.at, listOf(item.id), Placed.ALL, text)
            }
            if (field.name != NET_CLASS_FIELD) continue
            val name = textOf(item, field)
            if (name.isEmpty() || name == classes.default.name || name in classes.classes) continue
            report(Check.UNDEFINED_NET_CLASS, at, listOf(item.id), Placed.FIRST, "Netclass $name is not defined")
        }
    }
}

private const val NET_CLASS_FIELD = "Netclass"

private fun SheetScope.textOf(item: SchematicItem, field: Field): String = when (item) {
    is Symbol -> design.fieldText(PlacedSymbol(place, item), field)
    is Label -> design.texts.shown(field.text, TextOwner.OfLabel(place, item))
    else -> design.texts.shown(field.text, TextOwner.OfSheet(place))
}

/** Checks that references agree with those that the same symbols have where their sheet is shown first. */
internal fun SheetScope.checkReferenceSuffixes() {
    if (!design.schematic.settings.usesReferenceSuffixes) return
    val first = place.file?.let(design.schematic.hierarchy::showing)?.firstOrNull() ?: return
    for (symbol in symbols) {
        val instance = symbol.instance ?: continue
        val original = PlacedSymbol(first, symbol.symbol)
        val text = when {
            instance.lacksSuffix -> "Reference ${instance.reference} was saved without the suffix ${place.referenceSuffix}"
            first !== place && !design.symbols.hasDifferentUnits(symbol.symbol) && !instance.reference.startsWith("#") &&
                symbol.isNumbered && original.isNumbered && symbol.baseReference != original.baseReference ->
                "Reference ${design.reference(symbol)} does not share the base of ${design.reference(original)}"
            else -> continue
        }
        report(Check.REFERENCE_SUFFIX_MISMATCH, symbol.symbol.at, listOf(symbol.symbol.id), Placed.FIRST, text)
    }
}

/** Ends of wires and pins off the grid, once for each file. */
internal fun SheetScope.checkGrid() {
    if (!isFirstOfFile || !findings.isOn(Check.OFF_GRID)) return
    val grid = design.settings.grid
    fun isOff(p: Point) = p.x % grid != 0 || p.y % grid != 0
    for (item in wiring.items) {
        val ends = when {
            item.kind.isLine -> listOf(item.at, item.end).filter(::isOff).take(1)
            item.kind == Kind.BUS_WIRE_ENTRY -> listOf(item.at, item.end).filter(::isOff)
            else -> continue
        }
        for (end in ends) report(Check.OFF_GRID, end, listOf(item.id), Placed.FIRST)
    }
    for (symbol in symbols) {
        val pins = wiring.pinsOf(symbol.symbol.id).map { wiring.items[it] }
        val pin = pins.filter { it.pin?.type != PinType.NO_CONNECT && isOff(it.at) }.minByOrNull { it.id } ?: continue
        report(Check.OFF_GRID, pin)
    }
}
