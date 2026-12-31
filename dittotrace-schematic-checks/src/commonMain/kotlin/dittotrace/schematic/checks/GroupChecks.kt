package dittotrace.schematic.checks

import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.model.compareNatural
import dittotrace.model.lookalike
import dittotrace.schematic.FieldKind
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.PinType
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.connectivity.Connectable.Kind
import dittotrace.schematic.connectivity.Net
import dittotrace.schematic.partSuffix

/**
 * A check of things that belong together wherever they are in the design. Each sheet gives what it has of them under keys, and
 * only the groups whose keys an edit touches are judged again.
 */
internal abstract class GroupCheck<F : Any>(vararg val checks: Check) {
    abstract fun collect(sheet: SheetScope, add: (key: String, fact: F) -> Unit)

    /** Judges all that has one key, in the order of the sheets. */
    abstract fun judge(design: Design, facts: List<F>, findings: Findings)

    companion object {
        val ALL: List<GroupCheck<*>> =
            listOf(SingleGlobalLabels, LocalAndGlobalNames, SimilarNames, SharedPins, UnitsOfParts, Numbering, SheetSuffixes)
    }
}

/** A name that something on a sheet gives its net. */
internal class NamedItem(val place: SheetPlace, val id: Uuid, val at: Point, val name: String, val kind: Kind, val isGlobal: Boolean)

private val NAMING_LABELS = setOf(Kind.LOCAL_LABEL, Kind.GLOBAL_LABEL, Kind.HIERARCHICAL_LABEL)

private fun SheetScope.forEachName(visit: (NamedItem) -> Unit) {
    for (item in wiring.items) {
        val isNamed = item.pin?.let { it.power != null } ?: (item.kind in NAMING_LABELS)
        val claim = claimOf(item).takeIf { isNamed } ?: continue
        visit(NamedItem(place, item.id, item.at, claim.name.replace("{slash}", "/"), item.kind, claim.source.isGlobal))
    }
}

internal object SingleGlobalLabels : GroupCheck<NamedItem>(Check.SINGLE_GLOBAL_LABEL) {
    override fun collect(sheet: SheetScope, add: (String, NamedItem) -> Unit) =
        sheet.forEachName { if (it.kind == Kind.GLOBAL_LABEL) add(it.name, it) }

    override fun judge(design: Design, facts: List<NamedItem>, findings: Findings) {
        val label = facts.singleOrNull() ?: return
        val path = label.place.path
        findings.add(Violation(checks[0], path, label.at, listOf(label.id), checks[0].title, listOf(path)))
    }
}

private fun Findings.addPair(check: Check, a: NamedItem, b: NamedItem) =
    add(Violation(check, a.place.path, a.at, listOf(a.id, b.id), check.title, listOf(a.place.path, b.place.path)))

internal object LocalAndGlobalNames : GroupCheck<NamedItem>(Check.LOCAL_AND_GLOBAL_LABEL, Check.LOCAL_AND_GLOBAL_POWER) {
    private val FIRST = compareBy<NamedItem>({ it.id }, { it.place.path })

    override fun collect(sheet: SheetScope, add: (String, NamedItem) -> Unit) =
        sheet.forEachName { if (it.kind != Kind.HIERARCHICAL_LABEL) add(it.name, it) }

    override fun judge(design: Design, facts: List<NamedItem>, findings: Findings) {
        val (global, local) = facts.partition { it.isGlobal }
        if (global.isEmpty() || local.isEmpty()) return
        val first = global.minWith(FIRST)
        val second = local.minWith(FIRST)
        val arePins = first.kind == Kind.PIN && second.kind == Kind.PIN
        findings.addPair(if (arePins) Check.LOCAL_AND_GLOBAL_POWER else Check.LOCAL_AND_GLOBAL_LABEL, first, second)
    }
}

internal object SimilarNames : GroupCheck<NamedItem>(Check.SIMILAR_LABELS, Check.SIMILAR_POWER, Check.SIMILAR_LABEL_AND_POWER) {
    override fun collect(sheet: SheetScope, add: (String, NamedItem) -> Unit) = sheet.forEachName { add(lookalike(it.name), it) }

    override fun judge(design: Design, facts: List<NamedItem>, findings: Findings) {
        if (facts.all { it.name == facts[0].name }) return
        val sorted = facts.sortedWith(compareBy({ it.place.path.toString() }, { it.id }))
        sorted.forEachIndexed { i, a ->
            for (b in sorted.subList(i + 1, sorted.size)) {
                if (a.name == b.name) continue
                if (a.kind == Kind.LOCAL_LABEL && b.kind == Kind.LOCAL_LABEL && a.place !== b.place) continue
                val check = when {
                    a.kind == Kind.PIN && b.kind == Kind.PIN -> Check.SIMILAR_POWER
                    a.kind == Kind.PIN || b.kind == Kind.PIN -> Check.SIMILAR_LABEL_AND_POWER
                    else -> Check.SIMILAR_LABELS
                }
                findings.addPair(check, a, b)
            }
        }
    }
}

/** Pins that several units of a part have, which must be on one net. */
internal object SharedPins : GroupCheck<SharedPins.PinOnNet>(Check.UNIT_NETS_DIFFER) {
    class PinOnNet(val path: UuidPath, val id: Uuid, val at: Point, val number: String, private val on: Net) {
        val net: String get() = on.name

        /** The name without the number that tells the net from others, which depends on the edits before. */
        val baseName: String get() = on.baseName
    }

    override fun collect(sheet: SheetScope, add: (String, PinOnNet) -> Unit) {
        for (symbol in sheet.symbols) {
            if ((sheet.design.symbols.drawn(symbol)?.unitCount ?: 1) < 2) continue
            val reference = sheet.design.reference(symbol)
            for (i in sheet.wiring.pinsOf(symbol.symbol.id)) {
                val item = sheet.wiring.items[i]
                val net = sheet.netOf(i).takeIf { it.name.isNotEmpty() } ?: continue
                val number = checkNotNull(item.pin).number
                add("$reference:$number", PinOnNet(sheet.place.path, item.id, item.at, number, net))
            }
        }
    }

    override fun judge(design: Design, facts: List<PinOnNet>, findings: Findings) {
        if (facts.all { it.net == facts[0].net }) return
        val sorted = facts.sortedWith(compareBy({ it.baseName }, { it.id }, { it.path }))
        val first = sorted[0]
        val other = sorted.first { it.net != first.net }
        val text = "Pin ${first.number} is connected to both ${other.net} and ${first.net}"
        findings.add(Violation(checks[0], other.path, other.at, listOf(other.id, first.id), text, listOf(other.path, first.path)))
    }
}

/** Parts of several units: whether all are placed, and with the same footprint. */
internal object UnitsOfParts : GroupCheck<PlacedSymbol>(
    Check.UNIT_FOOTPRINTS_DIFFER,
    Check.MISSING_UNIT,
    Check.MISSING_POWER_INPUT,
    Check.MISSING_INPUT,
    Check.MISSING_BIDIRECTIONAL,
) {
    private const val MAX_NAMES = 3

    override fun collect(sheet: SheetScope, add: (String, PlacedSymbol) -> Unit) {
        for (symbol in sheet.symbols) {
            if ((sheet.design.symbols.drawn(symbol)?.unitCount ?: 1) < 2) continue
            val reference = sheet.design.reference(symbol)
            if (reference.isNotEmpty() && !reference.endsWith('?')) add(reference, symbol)
        }
    }

    override fun judge(design: Design, facts: List<PlacedSymbol>, findings: Findings) {
        checkFootprints(design, facts, findings)
        val drawn = design.symbols.drawn(facts[0]) ?: return
        val placed = facts.mapTo(HashSet()) { it.unit }
        val missing = (1..drawn.unitCount).filter { it !in placed }
        if (missing.isEmpty()) return
        val reference = design.reference(facts[0])

        fun report(check: Check, units: List<Int>, text: (String) -> String) {
            if (units.isEmpty()) return
            val names = units.take(MAX_NAMES).joinToString(", ") { design.symbols.unitName(facts[0], it, withSeparator = false) }
            val list = if (units.size > MAX_NAMES) "[ $names, ... ]" else "[ $names ]"
            val path = facts[0].place.path
            findings.add(Violation(check, path, facts[0].symbol.at, listOf(facts[0].symbol.id), text(list), listOf(path)))
        }

        fun without(type: PinType) = missing.filter { unit -> drawn.hasPin(unit, type) }
        report(Check.MISSING_UNIT, missing) { "Symbol $reference has unplaced units $it" }
        report(Check.MISSING_POWER_INPUT, without(PinType.POWER_INPUT)) {
            "Symbol $reference has input power pins in units $it that are not placed"
        }
        report(Check.MISSING_INPUT, without(PinType.INPUT)) { "Symbol $reference has input pins in units $it that are not placed" }
        report(Check.MISSING_BIDIRECTIONAL, without(PinType.BIDIRECTIONAL)) {
            "Symbol $reference has bidirectional pins in units $it that are not placed"
        }
    }

    private fun LibrarySymbol.hasPin(unit: Int, type: PinType) = pins.any { (it.unit == 0 || it.unit == unit) && it.type == type }

    private fun checkFootprints(design: Design, facts: List<PlacedSymbol>, findings: Findings) {
        if (!findings.isOn(Check.UNIT_FOOTPRINTS_DIFFER)) return
        val footprints = facts.map { it to design.footprintOf(it) }.filter { it.second.isNotEmpty() }
        val (first, footprint) = footprints.firstOrNull() ?: return
        val same = footprints.filter { it.second == footprint && it.first.symbol.id == first.symbol.id && it.first.unit == first.unit }
        val reference = same.map { it.first }.minBy { it.place.path }
        for ((unit, other) in footprints) {
            if (other == footprint) continue
            val names = "${design.reference(reference, withUnit = true)} and ${design.reference(unit, withUnit = true)}"
            findings.add(
                Violation(
                    Check.UNIT_FOOTPRINTS_DIFFER,
                    unit.place.path,
                    unit.symbol.at,
                    listOf(reference.symbol.id, unit.symbol.id),
                    "Different footprints assigned to $names",
                    listOf(reference.place.path, unit.place.path),
                ),
            )
        }
    }
}

/** Whether every part has a number of its own, and the units of one part are of the same kind. */
internal object Numbering :
    GroupCheck<PlacedSymbol>(Check.NOT_NUMBERED, Check.EXTRA_UNIT, Check.DUPLICATE_REFERENCE, Check.UNIT_VALUES_DIFFER) {
    private fun isPart(design: Design, symbol: PlacedSymbol): Boolean =
        design.symbols.drawn(symbol)?.isPower != true && !symbol.baseReference.startsWith('#')

    override fun collect(sheet: SheetScope, add: (String, PlacedSymbol) -> Unit) {
        val design = sheet.design
        for (symbol in sheet.symbols) {
            if (!isPart(design, symbol)) continue
            val base = symbol.baseReference
            val units = design.symbols.drawn(symbol)?.unitCount ?: 1
            if (!base.last().isDigit()) {
                val unit = if (units > 1 && symbol.unit > 0) " (unit ${symbol.unit})" else ""
                sheet.addAlone(Check.NOT_NUMBERED, symbol, "Item not annotated: ${base.removeSuffix("?")}?$unit")
            } else {
                if (units < symbol.unit) {
                    val name = base + design.symbols.unitName(symbol, symbol.unit)
                    sheet.addAlone(
                        Check.EXTRA_UNIT,
                        symbol,
                        "Error: symbol $name (unit ${symbol.unit}) exceeds units defined ($units)",
                    )
                }
                add(base + design.symbols.partSuffix(symbol), symbol)
            }
        }
    }

    private fun SheetScope.addAlone(check: Check, symbol: PlacedSymbol, text: String) {
        findings.add(violation(check, text, listOf(symbol)))
    }

    private fun violation(check: Check, text: String, symbols: List<PlacedSymbol>) =
        Violation(check, symbols[0].place.path, symbols[0].symbol.at, symbols.map { it.symbol.id }, text, isOfOnePlace = false)

    private fun valueOf(symbol: PlacedSymbol): String = symbol.symbol.field(FieldKind.VALUE)?.text.orEmpty().ifEmpty { "~" }

    override fun judge(design: Design, facts: List<PlacedSymbol>, findings: Findings) {
        if (facts.size < 2) return
        val sorted = facts.sortedWith(
            Comparator<PlacedSymbol> { a, b -> compareNatural(valueOf(a), valueOf(b)) }.thenBy { valueOf(it) }.thenBy { it.unit }
                .thenBy { it.place.number }.thenBy { it.symbol.at.x }.thenBy { it.symbol.at.y }.thenBy { it.symbol.id },
        )
        for (i in 1..<sorted.size) checkPair(design, sorted[i - 1], sorted[i], findings)
    }

    private fun checkPair(design: Design, a: PlacedSymbol, b: PlacedSymbol, findings: Findings) {
        val unitsOfA = design.symbols.drawn(a)?.unitCount
        val unitsOfB = design.symbols.drawn(b)?.unitCount
        val suffix = design.symbols.partSuffix(a)

        fun name(symbol: PlacedSymbol) = symbol.baseReference + design.symbols.unitName(a, symbol.unit) + suffix
        when {
            a.unit == b.unit -> {
                val name = if ((unitsOfA ?: 1) > 1) name(a) else a.baseReference + suffix
                findings.add(violation(Check.DUPLICATE_REFERENCE, "Duplicate items $name", listOf(a, b)))
            }
            unitsOfA != null && unitsOfB != null && unitsOfA != unitsOfB -> {
                val text = "Differing unit counts for item ${name(a)} and ${name(b)}"
                findings.add(violation(Check.DUPLICATE_REFERENCE, text, listOf(a, b)))
            }
            valueOf(a) != valueOf(b) -> {
                val text = "Different values for ${name(a)} (${valueOf(a)}) and ${name(b)} (${valueOf(b)})"
                findings.add(violation(Check.UNIT_VALUES_DIFFER, text, listOf(a, b)))
            }
        }
    }
}

/** Whether the copies of a sheet can be told apart by the suffixes they give to references. */
internal object SheetSuffixes : GroupCheck<SheetPlace>(Check.DUPLICATE_SHEET_SUFFIX) {
    override fun collect(sheet: SheetScope, add: (String, SheetPlace) -> Unit) {
        if (sheet.design.schematic.settings.usesReferenceSuffixes) add("${sheet.place.file}\n${sheet.place.referenceSuffix}", sheet.place)
    }

    override fun judge(design: Design, facts: List<SheetPlace>, findings: Findings) {
        val first = facts[0]
        for (other in facts.drop(1)) {
            val sheet = other.sheet ?: continue
            val parent = other.parent?.path ?: continue
            val items = listOfNotNull(sheet.id, first.sheet?.id)
            findings.add(Violation(checks[0], parent, sheet.at, items, checks[0].title, listOfNotNull(parent, first.parent?.path)))
        }
    }
}
