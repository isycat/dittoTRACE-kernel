package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.sync.ChangeId.Kind
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.expressions.VariableText
import dittotrace.geometry.Point
import dittotrace.model.LibraryId
import dittotrace.model.Severity
import dittotrace.model.StackedPins
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.netlist.NetlistSource
import dittotrace.netlist.belowTop
import dittotrace.netlist.text
import dittotrace.schematic.Attributes
import dittotrace.schematic.Field
import dittotrace.schematic.FieldKind
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.Schematic
import dittotrace.schematic.Symbol
import dittotrace.schematic.TextOwner
import dittotrace.schematic.editing.BoardReference
import dittotrace.schematic.editing.BoardReferenceResult
import dittotrace.schematic.editing.SheetDraft
import dittotrace.schematic.editing.baseReferences
import dittotrace.schematic.editing.variant
import dittotrace.schematic.editing.withBoardReferences
import dittotrace.schematic.editing.withVariant
import dittotrace.schematic.find
import dittotrace.schematic.named
import kotlin.random.Random

/** A symbol, the footprint for it, and the nets on the pads of that by their numbers, without the sheets they are named after. */
internal class Linked(val placed: PlacedSymbol, val footprint: Footprint, val nets: Map<String, String>)

/** What the parts of an update of a schematic share: the notes, and the sheets under change. */
internal class SchematicChange(val source: NetlistSource, private val random: Random, chosen: (ChangeId) -> Boolean) :
    UpdateNotes(chosen) {
    val schematic: Schematic get() = source.symbols.schematic
    private val drafts = HashMap<String, SheetDraft>()
    private val handles = HashMap<String, Map<Uuid, Int>>()

    fun name(it: PlacedSymbol): String = source.symbols.reference(it)

    fun draft(file: String): SheetDraft = drafts.getOrPut(file) { SheetDraft(schematic.files.getValue(file), Uuid.random(random)) }

    fun handle(file: String, id: Uuid): Int = handles.getOrPut(file) {
        HashMap<Uuid, Int>().also { map -> schematic.files.getValue(file).items.forEach { handle, item -> map[item.id] = handle } }
    }.getValue(id)

    fun edit(it: PlacedSymbol, change: SheetDraft.(Symbol) -> Symbol) {
        val file = it.place.file ?: return
        val draft = draft(file)
        val handle = handle(file, it.symbol.id)
        draft[handle] = draft.change(draft[handle] as Symbol)
    }

    fun done(): Schematic = drafts.entries.fold(schematic) { result, (file, draft) -> result.withFile(file, draft.done()) }
}

internal class SchematicUpdater(
    given: NetlistSource,
    private val board: Board,
    private val options: SchematicUpdateOptions,
    random: Random,
    chosen: (ChangeId) -> Boolean,
) {
    private val variant = options.scope.variant
    private val source = if (variant.isEmpty()) given else given.withVariant(variant)
    private val change = SchematicChange(source, random, chosen)
    private val symbols = source.symbols
    private val parts = symbols.all.filter { symbols.drawn(it)?.isPower != true && !source.reference(it).startsWith('#') }

    fun run(): SchematicUpdate {
        val linked = linked()
        reportMissing(linked)
        val swapped = if (options.updatesNets && options.swapsUnits) swapUnits(linked) else emptySet()
        for (it in linked) {
            if (it !in swapped) update(it)
            if (options.updatesFields) updateFields(it)
        }
        if (options.updatesNets) NetUpdate(change, linked, swapped, options.swapsPins, options.labelSize).run()
        var schematic = change.done()
        if (options.updatesReferences) schematic = schematic.withBoardReferences(references(linked.filter { it !in swapped }))
        return SchematicUpdate(schematic, change.notes)
    }

    /** All symbols of the parts that are on the board. */
    private fun linked(): List<Linked> {
        val byPath = HashMap<UuidPath, PlacedSymbol>()
        val byReference = HashMap<String, PlacedSymbol>()
        for (it in parts) {
            byPath[it.place.path.belowTop + it.symbol.id] = it
            byReference.getOrPut(source.reference(it)) { it }
        }
        val moved = movedSymbols(byPath)
        val found = LinkedHashMap<List<PlacedSymbol>, MutableList<Footprint>>()
        for (footprint in board.all<Footprint>()) {
            if (Footprint.Attribute.BOARD_ONLY in footprint) continue
            val path = footprint.origin.path
            if (options.matchesBySymbol && path.steps.isEmpty()) {
                change.warn("Footprint ${footprint.reference} has no symbol.")
                continue
            }
            val symbol = if (options.matchesBySymbol) byPath[path] ?: moved[footprint.id] else byReference[footprint.reference]
            if (symbol == null) {
                change.fail("Cannot find a symbol for footprint ${footprint.reference}.")
            } else {
                found.getOrPut(unitsOf(symbol)) { ArrayList() } += footprint
            }
        }
        return found.flatMap { (units, footprints) ->
            val footprint = footprintOf(units, footprints)
            val nets = HashMap<String, String>()
            for (pad in footprint.pads) if (pad.net != 0) nets[pad.number] = shortName(board.nets.name(pad.net))
            units.map { Linked(it, footprint, nets) }
        }
    }

    /** The symbols that are on another sheet than their footprints know, by the ids of those. */
    private fun movedSymbols(byPath: Map<UuidPath, PlacedSymbol>): Map<Uuid, PlacedSymbol> {
        val lost = board.all<Footprint>().filter { it.origin.path.steps.isNotEmpty() && it.origin.path !in byPath }.toList()
        if (lost.isEmpty()) return emptyMap()
        val linked = board.all<Footprint>().mapTo(HashSet()) { it.origin.path }
        val free = byPath.filterKeys { it !in linked }.values.groupBy { it.symbol.id }
        val byId = lost.groupBy { it.origin.path.steps.last() }
        val found = HashMap<Uuid, PlacedSymbol>()
        for ((id, footprints) in byId) {
            val symbols = free[id].orEmpty()
            for (footprint in footprints) {
                val symbol = symbols.find { source.reference(it).equals(footprint.reference, ignoreCase = true) }
                    ?: symbols.singleOrNull()?.takeIf { footprints.size == 1 } ?: continue
                found[footprint.id] = symbol
            }
        }
        return found
    }

    private fun unitsOf(it: PlacedSymbol): List<PlacedSymbol> =
        if (it.isNumbered && (symbols.drawn(it)?.unitCount ?: 1) > 1) source.unitsOf(it) else listOf(it)

    /** The footprint of a part itself, where others may be there for variants of the design. */
    private fun footprintOf(units: List<PlacedSymbol>, footprints: List<Footprint>): Footprint {
        if (footprints.size == 1) return footprints[0]
        val own = units.firstNotNullOfOrNull { LibraryId.parse(source.text(it, FieldKind.FOOTPRINT)) }
        val ofVariants = units.flatMapTo(HashSet()) { unit ->
            unit.instance?.variants.orEmpty().values.mapNotNull { it.fields[FOOTPRINT_FIELD]?.let(LibraryId::parse) }
        }
        val (others, candidates) = footprints.partition { it.source in ofVariants && it.source != own }
        val chosen = candidates.firstOrNull() ?: others.first()
        for (other in candidates.drop(1)) change.fail("Footprints ${chosen.reference} and ${other.reference} belong to the same symbol.")
        return chosen
    }

    private fun reportMissing(linked: List<Linked>) {
        val present = linked.mapTo(HashSet()) { it.placed.place.path to it.placed.symbol.id }
        for (it in parts) {
            if (isLeftOut(it) || it.place.path to it.symbol.id in present || source.areas.attributes(it).isExcludedFromBoard) continue
            change.warn("${change.name(it)} is not on the board.")
        }
    }

    private fun isLeftOut(it: PlacedSymbol) = options.scope.leftOut.isNotEmpty() &&
        source.unitsOf(it).any { unit -> unit.place.path.belowTop + unit.symbol.id in options.scope.leftOut }

    private fun swapUnits(linked: List<Linked>): Set<Linked> {
        val swapped = HashSet<Linked>()
        for (part in linked.groupBy { it.footprint }.values) {
            if (part.size < 2 || symbols.drawn(part[0].placed)?.hasLockedUnits == true) continue
            swapUnitsOf(part.sortedBy { it.placed.unit }, swapped)
        }
        return swapped
    }

    /** Gives the units of one part, [sorted] by their numbers, the numbers that the board has them as. */
    private fun swapUnitsOf(sorted: List<Linked>, swapped: MutableSet<Linked>) {
        val onBoard = HashMap<String, String>()
        val units = sorted.map { unit ->
            val nets = source.boardNets(unit.placed, unit.nets) ?: return@map null
            if (nets.any { (pin, net) -> onBoard.getOrPut(pin) { net } != net }) return@map null
            UnitPins(unit.placed.unit, symbols.drawn(unit.placed)?.pinNumbers(unit.placed.unit).orEmpty(), drawnNets(unit.placed))
        }
        val wanted = (if (null in units) null else unitsAsOnBoard(units.filterNotNull(), onBoard)) ?: return
        val change = sorted[0].footprint.change(Kind.UNIT)
        if (!this.change.isChosen(change)) return
        for ((unit, number) in sorted.zip(wanted)) {
            val placed = unit.placed
            if (number == placed.unit) continue
            this.change.edit(placed) { symbol ->
                val instances = symbol.instances.map { if (it.path == placed.place.path) it.copy(unit = number) else it }
                symbol.copy(unit = number, instances = instances)
            }
            val to = "${source.reference(placed)}${symbols.unitName(placed, number)}"
            this.change.wants(change, "Changed unit ${this.change.name(placed)} to $to.")
            swapped += unit
        }
    }

    /** The nets of the pins of a symbol as the schematic has them, by their numbers. */
    private fun drawnNets(it: PlacedSymbol): Map<String, String> {
        val sheet = source.nets.sheet(it.place.path) ?: return emptyMap()
        val nets = HashMap<String, String>()
        for (at in sheet.wiring.pinsOf(it.symbol.id)) {
            val item = sheet.wiring.items[at]
            val name = source.nets.netOf(it.place.path, item.id)?.let { net -> shortName(net.name) }.orEmpty()
            for (number in StackedPins.parse(checkNotNull(item.pin).number).expanded()) nets[number] = name
        }
        return nets
    }

    private fun references(all: List<Linked>): List<Pair<PlacedSymbol, String>> {
        val linked = all.filter {
            change.isChosen(it.footprint.change(Kind.REFERENCE)) ||
                source.reference(it.placed) == it.footprint.reference
        }
        val references = symbols.baseReferences(linked.map { BoardReference(it.placed, it.footprint.reference) })
        val accepted = ArrayList<Pair<PlacedSymbol, String>>()
        for ((it, result) in linked.zip(references)) {
            val new = it.footprint.reference
            if (source.reference(it.placed) == new || it.placed.symbol.field(FieldKind.REFERENCE).hasVariables) continue
            when (result) {
                is BoardReferenceResult.Accepted -> {
                    accepted += it.placed to result.base
                    change.wants(it.footprint.change(Kind.REFERENCE), "Changed reference ${change.name(it.placed)} to $new.")
                }
                is BoardReferenceResult.LacksSuffix ->
                    change.fail("Cannot change ${change.name(it.placed)} to $new, which lacks the suffix ${result.suffix} of its sheet.")
                BoardReferenceResult.NotForAll ->
                    change.fail("Cannot change ${change.name(it.placed)} to $new, as not all of its units and sheets can have that.")
            }
        }
        return accepted
    }

    private fun update(it: Linked) {
        val name = change.name(it.placed)
        fun text(kind: FieldKind, new: String) {
            val field = it.placed.symbol.field(kind)
            val old = field?.let { own -> symbols.text(it.placed, own) }.orEmpty()
            if (old == new || field.hasVariables) return
            val id = it.footprint.change(if (kind == FieldKind.VALUE) Kind.VALUE else Kind.FOOTPRINT)
            if (!change.wants(id, "Changed $name ${kind.fixedName.orEmpty().lowercase()} from '$old' to '$new'.")) return
            setText(it.placed, kind, checkNotNull(kind.fixedName), new)
        }
        if (options.updatesFootprints) text(FieldKind.FOOTPRINT, it.footprint.source.toString())
        if (options.updatesValues) text(FieldKind.VALUE, it.footprint.value.takeIf { value -> value != "~" }.orEmpty())
        if (options.updatesAttributes) updateAttributes(it, name)
    }

    private fun updateAttributes(it: Linked, name: String) {
        val shown = source.areas.attributes(it.placed)
        val path = it.placed.place.path
        val old = if (variant.isEmpty()) it.placed.symbol.attributes else it.placed.symbol.variant(path, variant).attributes

        /** What the symbol is to say itself: as before where that comes to what the board has, with what its sheet and areas say. */
        fun flag(attribute: Footprint.Attribute, isShown: Boolean, own: Boolean, title: String): Boolean {
            val onBoard = attribute in it.footprint
            if (onBoard == isShown || onBoard == own) return own
            val text = "${if (onBoard) "Set" else "Cleared"} '$title' of $name."
            return if (change.wants(it.footprint.change(Kind.ATTRIBUTE, title), text)) onBoard else own
        }
        val new = Attributes(
            flag(
                Footprint.Attribute.NOT_IN_SIMULATION,
                shown.isExcludedFromSimulation,
                old.isExcludedFromSimulation,
                "Exclude from simulation",
            ),
            flag(Footprint.Attribute.NOT_IN_BOM, shown.isExcludedFromParts, old.isExcludedFromParts, "Exclude from bill of materials"),
            old.isExcludedFromBoard,
            flag(
                Footprint.Attribute.NOT_IN_POSITION_FILES,
                shown.isExcludedFromPositions,
                old.isExcludedFromPositions,
                "Exclude from position files",
            ),
            flag(Footprint.Attribute.NOT_FITTED, shown.isNotFitted, old.isNotFitted, "Do not populate"),
        )
        if (new == old) return
        change.edit(it.placed) { symbol ->
            if (variant.isEmpty()) {
                symbol.copy(attributes = new)
            } else {
                symbol.withVariant(path, variant, symbol.variant(path, variant).copy(attributes = new))
            }
        }
    }

    /** Gives a field of the symbol its [text], in the variant of the board where that is laid out for one. */
    private fun setText(it: PlacedSymbol, kind: FieldKind, name: String, text: String) = change.edit(it) { symbol ->
        if (variant.isEmpty()) return@edit symbol.withField(kind, name, text)
        val own = symbol.variant(it.place.path, variant)
        val isUsual = own.symbol == null && symbol.fields.named(name)?.text == text
        symbol.withVariant(it.place.path, variant, own.copy(fields = if (isUsual) own.fields - name else own.fields + (name to text)))
    }

    private fun setField(it: Linked, field: String, text: String) {
        val name = change.name(it.placed)
        val old = it.placed.symbol.fields.named(field)
        val kind = FieldKind.OF_SYMBOLS.find { fixed -> fixed.fixedName == field } ?: FieldKind.USER
        val isSame = if (old == null) kind != FieldKind.USER && text.isEmpty() else old.hasVariables || shown(it.placed, old) == text
        if (isSame) return
        val note = if (old == null) "Added field '$field' of $name as '$text'." else "Changed field '$field' of $name to '$text'."
        if (change.wants(it.footprint.change(Kind.FIELD, field), note)) setText(it.placed, kind, field, text)
    }

    private fun shown(it: PlacedSymbol, field: Field): String {
        val owner = TextOwner.OfSymbol(it)
        return if (variant.isEmpty()) source.texts.shown(owner, field) else source.texts.shown(symbols.text(it, field), owner)
    }

    private fun updateFields(it: Linked) {
        val name = change.name(it.placed)
        val onBoard = it.footprint.sharedFields.associate { field -> field.name to field.value }
        for ((field, text) in onBoard) setField(it, field, text)

        // A variant can have other texts than the design, but not fewer fields.
        if (variant.isNotEmpty()) return
        for (field in it.placed.symbol.fields) {
            val isKept = field.kind != FieldKind.USER || field.isPrivate
            if (isKept || field.name in onBoard || field.name in OWN_FIELDS) continue
            if (!change.wants(it.footprint.change(Kind.FIELD, field.name), "Removed field '${field.name}' of $name.")) continue
            change.edit(it.placed) { symbol -> symbol.copy(fields = symbol.fields.filter { own -> own.name != field.name }) }
        }
    }

    private fun Symbol.withField(kind: FieldKind, name: String, text: String): Symbol {
        val hasIt = if (kind == FieldKind.USER) fields.named(name) != null else fields.find(kind) != null
        if (!hasIt) return copy(fields = fields + Field(kind, name, StyledText(text, NEW_FIELD), at, isVisible = false))
        return copy(fields = fields.map { if (it.kind == kind && (kind != FieldKind.USER || it.name == name)) it.withText(text) else it })
    }

    private companion object {
        val NEW_FIELD = TextFormat(Point(12_700, 12_700))
    }
}

internal val Field?.hasVariables: Boolean get() = this != null && VariableText.hasVariables(text)

/** The name of a net without the sheet it belongs to. */
internal fun shortName(net: String): String = net.substringAfterLast('/')
