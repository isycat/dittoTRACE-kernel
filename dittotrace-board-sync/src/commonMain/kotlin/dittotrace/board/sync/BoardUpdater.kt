package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.Generator
import dittotrace.board.NetItem
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.checks.FootprintLibraries
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.connectivity.Node
import dittotrace.board.editing.exchangedFor
import dittotrace.board.editing.withoutAll
import dittotrace.board.find
import dittotrace.board.renewed
import dittotrace.board.sync.ChangeId.Kind
import dittotrace.drawing.box
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.LibraryId
import dittotrace.model.Lookup
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import kotlin.random.Random

/** Whether a footprint from [board] is the one that a symbol asks for with [wanted], which can leave out the library. */
internal fun isSameFootprint(board: LibraryId, wanted: LibraryId): Boolean =
    if (wanted.isLegacy) board.name == wanted.name else board == wanted

internal class BoardUpdater(
    private val board: Board,
    private val log: UpdateLog,
    private val libraries: FootprintLibraries,
    private val options: BoardUpdateOptions,
    private val random: Random,
) {
    private val design = log.design
    private val connectivity by lazy { Connectivity.of(board) }
    private val slots = ArrayList<Slot>().also { list ->
        board.items.forEach { handle, item -> if (item is Footprint) list += Slot(handle, item) }
    }
    private val byReference: Map<String, List<Slot>> = slots.groupBy { it.footprint.reference.uppercase() }
    private val byPath: Map<UuidPath, List<Slot>> = slots.groupBy { it.footprint.origin.path }
    private val byId: Map<Uuid, List<Slot>> = slots.groupBy { it.footprint.id }
    private val moved = MovedParts(slots.map { it.footprint }, design)
    private val used = HashSet<Slot>()
    private val added = ArrayList<Slot>()
    private val updates = FootprintUpdates(log, options)
    private val groups = GroupUpdates(board, log)
    private val newPlace: Point by lazy { placeForNew() }

    fun run(): BoardUpdate {
        val placed = ArrayList<Pair<DesignPart, Slot>>()
        for (part in design.parts) {
            if (part.part.attributes.isExcludedFromBoard) continue
            update(part)?.let { placed += part to it }
        }
        val before = slots.filter { it.handle != null }.map { board.items[checkNotNull(it.handle)] as Footprint to it }
        log.renamed.compare(board.nets, log.nets, before.map { (was, slot) -> was to slot.footprint })
        val removed = unused()
        val others = connected()
        if (options.updatesGroups) groups.nest()
        for ((part, slot) in placed) checkPins(part, slot.footprint)
        var updated = board.copy(nets = log.nets).edited {
            for (slot in slots) {
                when {
                    slot.handle == null -> add(slot.footprint)
                    slot in removed -> Unit
                    slot.footprint !== board.items[slot.handle] -> set(slot.handle, slot.footprint)
                }
            }
            for ((handle, item) in others) set(handle, item)
            groups.forEachChange { handle, group ->
                when {
                    handle == null -> group?.let { add(it) }
                    group == null -> remove(handle)
                    else -> set(handle, group)
                }
            }
        }
        // Groups and the like are not to hold what is gone.
        updated = updated.withoutAll(removed.mapNotNullTo(HashSet()) { it.handle })
        updated = connectivity.after(updated).settled().board
        updated = updated.withoutUnusedNets().withChains(log).let { it.copy(variants = variants(it)) }
        return BoardUpdate(updated, log.notes, added.map { it.footprint.id })
    }

    /** Brings the footprints of [part] up to date, and gives the one that is not only for a variant. */
    private fun update(part: DesignPart): Slot? {
        if (part.footprint.isLegacy) {
            log.warn(
                "Warning: ${part.reference} footprint '${part.footprint}' is missing a library name. Use the full " +
                    "'Library:Footprint' format to avoid repeated update notifications.",
            )
        }
        val ofPart = slotsOf(part)
        for (slot in ofPart.all) {
            log.within(slot.adding) {
                slot.footprint = updates.updated(slot.footprint, part)
                if (options.updatesGroups) groups.put(slot.footprint, design.groupOf(part))
            }
        }
        if (!part.footprint.isEmpty) VariantUpdate(part, ofPart.all, ofPart.base, options, log).run()
        return ofPart.base
    }

    /** The footprint of a part, and the [others] that its variants ask for. */
    private class PartSlots(val base: Slot?, val others: List<Slot>) {
        val all = listOfNotNull(base) + others
    }

    private fun slotsOf(part: DesignPart): PartSlots {
        val candidates = candidates(part)
        val wanted = wantedFootprints(part)
        fun take(id: LibraryId) = candidates.find { it !in used && isSameFootprint(it.footprint.source, id) }
        fun leftOver() = candidates.find { slot -> slot !in used && wanted.none { isSameFootprint(slot.footprint.source, it) } }
        val base = (if (part.footprint.isEmpty) candidates.firstOrNull() else take(part.footprint))
            ?: leftOver()?.also { if (options.exchangesFootprints) exchange(it, part) }
            ?: if (!part.footprint.isEmpty || wanted.isEmpty()) add(part, part.footprint) else null
        base?.let(used::add)
        val others = wanted.filterNot { isSameFootprint(it, part.footprint) || isSameFootprint(part.footprint, it) }
            .mapNotNull { id -> (take(id) ?: add(part, id))?.also(used::add) }
        return PartSlots(base, others)
    }

    private fun candidates(part: DesignPart): List<Slot> {
        val named = if (options.matchesBySymbol) {
            part.paths.flatMap { byPath[it].orEmpty() }.distinct().ifEmpty { moved.footprintsOf(part).flatMap { byId[it.id].orEmpty() } }
                .sortedBy { it.handle }
        } else {
            byReference[part.reference.uppercase()].orEmpty()
        }
        val (onBoard, ofSchematic) = named.partition { Footprint.Attribute.BOARD_ONLY in it.footprint }
        for (slot in onBoard) {
            log.warn(
                "Found a footprint matching ${slot.footprint.reference}, but the footprint's 'Not in schematic' flag indicates " +
                    "there should be no matching symbol.",
            )
        }
        return ofSchematic
    }

    /** The footprint of the part, and those that take its place in variants. */
    private fun wantedFootprints(part: DesignPart): List<LibraryId> {
        val wanted = LinkedHashSet<LibraryId>()
        if (!part.footprint.isEmpty) wanted += part.footprint
        for (variant in part.part.variants) {
            val name = variant.text(FOOTPRINT_FIELD)
            if (name.isNullOrEmpty()) continue
            val id = variant.footprint
            if (id == null) {
                log.fail("Invalid footprint ID '$name' for variant '${variant.name}' on ${part.reference}.")
            } else {
                wanted += id
            }
        }
        return wanted.toList()
    }

    private fun load(id: LibraryId): Footprint? = (libraries.find(id) as? Lookup.Found)?.item?.copy(source = id)

    private fun add(part: DesignPart, id: LibraryId): Slot? {
        if (id.isEmpty) {
            log.fail("Cannot add ${part.reference} (no footprint assigned).")
            return null
        }
        val footprint = load(id)
        if (footprint == null) {
            log.fail("Cannot add ${part.reference} (footprint '$id' not found).")
            return null
        }
        val change = ChangeId(Kind.ADD_PART, "${part.path}", "$id")
        if (!log.wants(change, "Added ${part.reference} (footprint '$id').")) return null
        val ids = HashMap<Uuid, Uuid>()
        val placed = footprint.copy(transform = footprint.transform.copy(offset = newPlace), componentClasses = emptyList())
            .renewed { ids.getOrPut(it) { Uuid.random(random) } }
        return Slot(null, placed.onBoard(), change).also {
            slots += it
            added += it
        }
    }

    private fun exchange(slot: Slot, part: DesignPart) {
        val footprint = slot.footprint
        if (part.footprint.isEmpty) return log.fail("Cannot update ${part.reference} (no footprint assigned).")
        val new = load(part.footprint) ?: return log.fail("Cannot update ${part.reference} (footprint '${part.footprint}' not found).")
        val change = "${footprint.reference} footprint from '${footprint.source}' to '${part.footprint}'"
        val isKept = footprint.isLocked && !options.changesLockedFootprints
        if (isKept) log.warn("Could not change $change (footprint is locked).")
        if (isKept || !log.wants(footprint.change(Kind.FOOTPRINT), "Changed $change.")) return
        slot.footprint = footprint.exchangedFor(new.onBoard(), options.exchange, board.layers.enabled.copper.size, random)
        added += slot
    }

    /** The footprint with its holes through all layers of this board, unless it is made for boards of a certain number. */
    private fun Footprint.onBoard(): Footprint = if (stackup != null) {
        this
    } else {
        copy(pads = pads.map { if (it.kind == Pad.Kind.PLATED_HOLE) it.copy(layers = it.layers or board.layers.enabled.copper) else it })
    }

    /** Below the board where it has an edge, and else in the middle of the page of an empty one. */
    private fun placeForNew(): Point {
        if (board.items.size == 0) return board.paper.run { Point((width / 2 * NM_PER_MIL).toInt(), (height / 2 * NM_PER_MIL).toInt()) }
        var edge = Box.EMPTY
        board.items.forEach { _, item ->
            val drawings = if (item is Footprint) item.placed.drawings else listOf(item)
            for (it in drawings) if (it is BoardShape && it.layer == Layer.EDGE_CUTS) edge = edge.merged(it.graphic.box)
        }
        return if (edge.width > 0 || edge.height > 0) Point(edge.center.x, edge.bottom + BELOW) else Point.ZERO
    }

    private fun isRemovable(footprint: Footprint, isStale: Boolean): Boolean {
        val isUnwanted = (options.removesUnusedFootprints || isStale) && Footprint.Attribute.BOARD_ONLY !in footprint
        val isKeptByLock = isUnwanted && footprint.isLocked && !options.changesLockedFootprints
        if (isKeptByLock) log.warn("Could not remove unused footprint ${footprint.reference} (footprint is locked).")
        return isUnwanted && !isKeptByLock
    }

    private fun partOf(footprint: Footprint) =
        if (options.matchesBySymbol) design.part(footprint.origin.path) else design.part(footprint.reference)

    /**
     * The footprints that no part needs and that go away. Those that stay still say which symbol they were for, so that they are its
     * again when it comes back.
     */
    private fun unused(): Set<Slot> {
        val removed = HashSet<Slot>()
        for (slot in slots.filter { it !in used }) {
            val footprint = slot.footprint
            val part = partOf(footprint)?.takeIf { !it.part.attributes.isExcludedFromBoard }
            // A footprint that no variant asks for any longer is not needed, though its part is still there.
            val hasVariants = part?.part?.variants.orEmpty().isNotEmpty() || footprint.variants.isNotEmpty()
            val isStale = part != null && options.exchangesFootprints && hasVariants
            if (part != null && !isStale) continue
            if (isRemovable(footprint, isStale) &&
                log.wants(footprint.change(Kind.REMOVE_PART), "Removed unused footprint ${footprint.reference}.")
            ) {
                removed += slot
            } else {
                slot.footprint = withNetsRenamed(footprint)
            }
        }
        return removed
    }

    /** A footprint that no part is for, with its pads on the nets that theirs are called now. */
    private fun withNetsRenamed(footprint: Footprint): Footprint {
        var isChanged = false
        val pads = footprint.pads.map { pad ->
            val name = board.nets.name(pad.net)
            val new = log.renamed.now(name)?.takeIf { pad.net != Nets.NONE } ?: return@map pad
            log.did("Reconnected ${footprint.reference} pin ${pad.number} from $name to $new.")
            isChanged = true
            pad.copy(net = log.net(new))
        }
        return if (isChanged) footprint.copy(pads = pads) else footprint
    }

    /**
     * The vias, zones and generators of vias whose net is not one of the schematic, by handle, on the net that what they are
     * joined to went to.
     */
    private fun connected(): Map<Int, BoardItem> {
        val changed = HashMap<Int, BoardItem>()
        board.items.forEach { handle, item ->
            val new = when (item) {
                is Via -> via(item)
                is Zone -> item.takeIf { it.isOnCopper && it.rule == null }?.let { zone(handle, it) }
                is Generator -> generator(item).takeIf { it !== item }
                else -> null
            }
            if (new != null) changed[handle] = new
        }
        return changed
    }

    private fun via(via: Via): Via? {
        val name = board.nets.name(via.net)
        val new = log.renamed.now(name)
        if (new == null) {
            if (name !in design.nets) log.warn("Via connected to unknown net ($name).")
            return null
        }
        log.did("Reconnected via from $name to $new.")
        return via.copy(net = log.net(new))
    }

    private fun generator(generator: Generator): Generator = generator.withNets { name ->
        val new = log.renamed.now(name) ?: name
        if (new != name) log.did("Reconnected ${generator.name} from $name to $new.")
        new
    }

    private fun zone(handle: Int, zone: Zone): Zone? {
        val name = board.nets.name(zone.net)
        val renamed = log.renamed.now(name)
        if (renamed == null && isStillThere(name)) return null
        val title = if (zone.name.isEmpty()) "copper zone" else "copper zone '${zone.name}'"
        val new = renamed.takeIf { name in design.nets } ?: netOfPads(handle, name) ?: renamed.orEmpty()
        if (new.isNotEmpty()) {
            log.did("Reconnected $title from $name to $new.")
            return zone.copy(net = log.net(new))
        }
        val layers = zone.layers.joinToString { board.layers.name(it) }
        log.warn(
            if (zone.name.isEmpty()) {
                "Copper zone on $layers has no pads connected to net \"$name\"."
            } else {
                "C${title.drop(
                    1,
                )} has no pads connected."
            },
        )
        return null
    }

    /** Whether the net called [name] is one of the schematic, or one of several that the pads of a pin that is left open are on. */
    private fun isStillThere(name: String): Boolean {
        if (name in design.nets) return true
        return name.substringBeforeLast('_') in design.nets && log.nets.find(name) in padNets
    }

    private val padNets: Set<Int> by lazy { slots.flatMapTo(HashSet()) { slot -> slot.footprint.pads.map { it.net } } }

    /** The net that the pads in the zone under [handle] are on now, if that is another than [name]. */
    private fun netOfPads(handle: Int, name: String): String? {
        for (island in connectivity.nodesOfItem(handle)) {
            for (node in connectivity.neighbours(island)) {
                if (node !is Node.PadNode || node.net != island.net) continue
                val slot = slotOf.getValue(node.key.handle)
                val net = slot.footprint.pads.find { it.id == node.pad.pad.id }?.let { log.nets.name(it.net) } ?: continue
                if (net.isNotEmpty() && net != name) return net
            }
        }
        return null
    }

    private val slotOf: Map<Int, Slot> by lazy { slots.filter { it.handle != null }.associateBy { checkNotNull(it.handle) } }

    private fun checkPins(part: DesignPart, footprint: Footprint) {
        val numbers = footprint.pads.mapTo(HashSet()) { it.number }
        for (pin in part.pins) {
            if (pin.number.isEmpty()) {
                val symbol = "Symbol ${part.reference} has pins with no number."
                log.fail("$symbol These pins can not be matched to pads in ${footprint.source}.")
            } else if (pin.number !in numbers) {
                log.fail("${part.reference} pad ${pin.number} not found in ${footprint.source}.")
            }
        }
    }

    private fun Board.withoutUnusedNets(): Board {
        val used = hashSetOf(Nets.NONE)
        items.forEach { _, item ->
            if (item is NetItem) used += item.net
            if (item is Footprint) item.pads.mapTo(used) { it.net }
        }
        val unused = nets.table.handles.filter { it !in used }
        if (unused.isEmpty()) return this
        for (net in unused) log.did("Removed unused net ${nets.name(net)}.")
        return copy(nets = nets.edited { unused.forEach(::remove) })
    }

    /** The variants of the design, by the names that the board has for them already, and any that a footprint of [updated] still has. */
    private fun variants(updated: Board): Map<String, String> {
        val names = board.variants.keys
        val used = HashSet<String>()
        updated.items.forEach { _, item -> if (item is Footprint) used += item.variants.keys }
        fun wants(name: String, text: String) = log.wants(ChangeId(Kind.VARIANT, "", name), text)
        val wanted = LinkedHashMap<String, String>()
        for ((name, description) in design.netlist.variants) {
            val known = names.find { it.equals(name, ignoreCase = true) }
            if (known == null) {
                if (wants(name, "Added variant '$name'.") || name in used) wanted[name] = description
            } else {
                val old = board.variants.getValue(known)
                val isNew = old != description && wants(known, "Updated description for variant '$known'.")
                wanted[known] = if (isNew) description else old
            }
        }
        for (name in names) {
            val isKnown = design.netlist.variants.keys.any { it.equals(name, ignoreCase = true) }
            if (!isKnown && (!wants(name, "Removed variant '$name'.") || name in used)) wanted[name] = board.variants.getValue(name)
        }
        return wanted
    }

    private companion object {
        /** How far below the edge of the board new footprints are put. */
        const val BELOW = 10_000_000
        const val NM_PER_MIL = 25_400
    }
}
