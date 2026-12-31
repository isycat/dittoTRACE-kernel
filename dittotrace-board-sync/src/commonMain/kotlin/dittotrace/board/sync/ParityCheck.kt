package dittotrace.board.sync

import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.ItemKey
import dittotrace.board.Pad
import dittotrace.board.checks.Violation
import dittotrace.board.checks.accepting
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.RuleBook
import dittotrace.geometry.Point
import dittotrace.model.Severity
import dittotrace.model.Uuid
import dittotrace.model.matchesWildcards
import dittotrace.netlist.Netlist

/** Finds where the board of [book] is not as the [netlist] of its schematic says. Both are taken as the variant has them whose texts the board shows. */
fun differences(book: RuleBook, netlist: Netlist): List<Violation> =
    ParityCheck(book, Design(netlist)).run().accepting(book.settings.exclusions)

private class ParityCheck(private val book: RuleBook, private val design: Design) {
    private val board = book.facts.board
    private val texts = book.facts.view.texts
    private val variant = texts.variant
    private val found = ArrayList<Violation>()

    /** A footprint under the handle it has on the board. */
    private class Placed(val handle: Int, val footprint: Footprint)

    private val footprints = ArrayList<Placed>().also { list ->
        board.items.forEach { handle, item -> if (item is Footprint) list += Placed(handle, item) }
    }

    fun run(): List<Violation> {
        duplicates()
        val byReference = footprints.groupBy { it.footprint.reference }
        for (part in design.parts) {
            val wanted = part.footprint(part.variant(variant))
            val candidates = byReference[part.reference].orEmpty()
            val placed = candidates.find { it.footprint.source == wanted } ?: candidates.firstOrNull()
            if (placed != null) {
                compare(part, placed)
            } else {
                val value = part.value(part.variant(variant))
                report(BoardCheck.MISSING_FOOTPRINT, "Missing footprint ${part.reference} ($value)", emptyList(), Point.ZERO)
            }
        }
        for (placed in footprints) {
            if (Footprint.Attribute.BOARD_ONLY in placed.footprint || design.part(placed.footprint.reference) != null) continue
            report(BoardCheck.EXTRA_FOOTPRINT, placed)
        }
        return found
    }

    private fun duplicates() {
        val first = HashMap<String, Placed>()
        for (placed in footprints) {
            val earlier = first.getOrPut(placed.footprint.reference.uppercase()) { placed }
            if (earlier === placed || Footprint.Attribute.BOARD_ONLY in placed.footprint) continue
            val check = BoardCheck.DUPLICATE_FOOTPRINT
            report(check, check.title, listOf(placed, earlier).map { ItemKey(it.handle) to it.footprint.id }, placed.footprint.at)
        }
    }

    private fun compare(part: DesignPart, placed: Placed) {
        val footprint = placed.footprint
        val inVariant = part.variant(variant)
        val value = footprint.field(FootprintField.VALUE)?.let { texts.shown(footprint, it) }.orEmpty()
        val wantedValue = part.value(inVariant)
        if (value != wantedValue) {
            report(BoardCheck.DIFFERS_FROM_SYMBOL, placed, "Value ($value) doesn't match symbol value ($wantedValue)")
        }
        val wanted = part.footprint(inVariant)
        if (footprint.source != wanted) {
            report(BoardCheck.DIFFERS_FROM_SYMBOL, placed, "${footprint.source} doesn't match footprint given by symbol ($wanted)")
        }
        val filters = part.part.footprintFilters.filter { it.isNotEmpty() }
        if (filters.isNotEmpty() && filters.none { footprint.fits(it) }) {
            val text = "${footprint.source} doesn't match symbol's footprint filters (${filters.joinToString(" ")})"
            report(BoardCheck.FOOTPRINT_FILTERS, placed, text)
        }
        attributes(part, placed)
        fieldDifference(part, footprint)?.let { report(BoardCheck.FIELD_DIFFERS_FROM_SYMBOL, placed, it) }
        pads(part, placed)
    }

    private fun Footprint.fits(filter: String) = matchesWildcards(filter, if (':' in filter) "$source" else source.name, ignoreCase = true)

    private fun attributes(part: DesignPart, placed: Placed) {
        val own = placed.footprint.inVariant(variant)
        val wanted = part.attributes(part.variant(variant))
        fun compare(isWanted: Boolean, attribute: Footprint.Attribute, name: String) {
            if (isWanted == (attribute in own)) return
            report(BoardCheck.DIFFERS_FROM_SYMBOL, placed, "${BoardCheck.DIFFERS_FROM_SYMBOL.title}: '$name' settings differ")
        }
        compare(wanted.isNotFitted, Footprint.Attribute.NOT_FITTED, "Do not populate")
        compare(wanted.isExcludedFromParts, Footprint.Attribute.NOT_IN_BOM, "Exclude from bill of materials")
        compare(wanted.isExcludedFromSimulation, Footprint.Attribute.NOT_IN_SIMULATION, "Exclude from simulation")
        compare(wanted.isExcludedFromPositions, Footprint.Attribute.NOT_IN_POSITION_FILES, "Exclude from position files")
    }

    private fun fieldDifference(part: DesignPart, footprint: Footprint): String? {
        val own = footprint.sharedFields.associateTo(HashMap()) { it.name to texts.shown(footprint, it) }
        footprint.variant(variant)?.let { own.putAll(it.fields) }
        for ((name, wanted) in part.fields(part.variant(variant))) {
            val text = own[name] ?: return "Missing symbol field '$name' in footprint"
            val isNoSheet = name == FootprintField.DATASHEET && text.isBlankSheet && wanted.isBlankSheet
            if (text != wanted && !isNoSheet) return "Field '$name' differs (PCB: '$text', Schematic: '$wanted')"
        }
        return null
    }

    private val String.isBlankSheet get() = isEmpty() || this == "~"

    private fun pads(part: DesignPart, placed: Placed) {
        val footprint = placed.footprint
        val numbers = HashSet<String>()
        footprint.pads.forEachIndexed { i, pad ->
            numbers += pad.number
            if (pad.isAperture || pad.kind == Pad.Kind.HOLE) return@forEachIndexed
            val text = padDifference(pad, part.pin(pad.number)) ?: return@forEachIndexed
            report(BoardCheck.NET_CONFLICT, text, listOf(ItemKey(placed.handle, ItemKey.Part.PAD, i) to pad.id), footprint.at)
        }
        for (pin in part.pins) {
            if (pin.number in numbers) continue
            val name = if (pin.net.startsWith(UNCONNECTED)) pin.number else "${pin.number} (${pin.net})"
            report(BoardCheck.NET_CONFLICT, placed, "No pad found for pin $name in schematic")
        }
    }

    private fun padDifference(pad: Pad, pin: PartPin?): String? {
        val net = board.nets.name(pad.net)
        val wanted = pin?.net.orEmpty()
        return when {
            net == wanted -> null
            pin == null -> "No corresponding pin found in schematic"
            net.isEmpty() -> "Pad missing net given by schematic ($wanted)"
            net.startsWith(UNCONNECTED) && net.startsWith(wanted) -> null
            pad.isLeftOpen && net.startsWith("${wanted}_") -> null
            else -> "Pad net ($net) doesn't match net given by schematic ($wanted)"
        }
    }

    private fun report(check: BoardCheck, placed: Placed, text: String = check.title) =
        report(check, text, listOf(ItemKey(placed.handle) to placed.footprint.id), placed.footprint.at)

    private fun report(check: BoardCheck, text: String, items: List<Pair<ItemKey, Uuid>>, at: Point) {
        val severity = book.settings.severity(check)
        if (severity != Severity.IGNORED) found += Violation(check, severity, text, items.map { it.first }, items.map { it.second }, at)
    }

    private companion object {
        const val UNCONNECTED = "unconnected-"
    }
}

/** Whether the pin of the pad is marked as one that nothing is to be connected to. */
internal val Pad.isLeftOpen: Boolean get() = "no_connect" in pinType
