package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.ChangesWhatWasTaken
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
    private val given: AnsweredBoard,
    private val log: UpdateLog,
    private val authors: Authors,
    private val libraries: FootprintLibraries,
    private val options: BoardUpdateOptions,
    private val random: Random,
) {
    private val board = given.board
    private val design = log.design
    private val connectivity = lazy { Connectivity.of(board) }
    private lateinit var plan: NetPlan
    private val slots = ArrayList<Slot>().also { list ->
        board.items.forEach { handle, item -> if (item is Footprint) list += Slot(handle, item) }
    }
    private val byReference: Map<String, List<Slot>> = slots.groupBy { it.footprint.reference.uppercase() }
    private val byPath: Map<UuidPath, List<Slot>> = slots.groupBy { it.footprint.origin.path }
    private val byId: Map<Uuid, List<Slot>> = slots.groupBy { it.footprint.id }
    private val moved = MovedParts(slots.map { it.footprint }, design)

    /** The parts that were taken off the board by hand, unless they are to come again anyway. */
    private val takenOff: Map<UuidPath, String> = board.taken.removedFrom(board)
    private val leavesOut = HashSet<UuidPath>()
    private val questions = LinkedHashSet<Question>()

    /** The places on the board of the footprints that gave way to others. */
    private val exchanged = ArrayList<Int>()

    /** The references of footprints whose part is gone and of which a person has to say what becomes of them. */
    private val leftReferences: Set<String> = if (options.overridesBoard) {
        emptySet()
    } else {
        moved.unlinked.filter { isAsked(it) && !isAnother(it) }.mapTo(HashSet()) { it.reference.uppercase() }
    }
    private val used = HashSet<Slot>()
    private val added = ArrayList<Slot>()
    private val updates = FootprintUpdates(log, authors, options) { plan }
    private val groups = GroupUpdates(board, log)
    private val newPlace: Point by lazy { placeForNew() }

    fun run(): BoardUpdate {
        val placed = design.parts.filter { !it.part.attributes.isExcludedFromBoard }.map { it to slotsOf(it) }
        plan = NetPlan(
            given,
            log,
            authors,
            placed.flatMap { (part, slots) ->
                slots.all.mapIndexed { i, slot -> LinkedFootprint(part, isFirst = i == 0, wasOf(slot), slot.footprint) }
            },
            connectivity,
        )
        for ((part, slots) in placed) update(part, slots)
        val removed = unused(placed.filter { (_, slots) -> slots.base?.handle == null }.map { it.first })
        if (options.updatesGroups) groups.nest()
        for ((part, slots) in placed) slots.base?.let { checkPins(part, it.footprint) }
        var updated = board.copy(nets = log.nets).edited {
            for (slot in slots) {
                when {
                    slot.handle == null -> add(slot.footprint)
                    slot in removed -> Unit
                    slot.footprint !== board.items[slot.handle] -> set(slot.handle, slot.footprint)
                }
            }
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
        val copper = CopperUpdate(given, plan, log, connectivity)
        updated = copper.updated(updated)
        plan.tellLeftovers(updated)
        val fit = ExchangeFit(board, updated, connectivity)
        exchanged.mapNotNullTo(questions, fit::question)
        updated = updated.withoutUnusedNets().withChains(log).let { it.copy(variants = variants(it)) }
        return done(updated, plan.questions() + copper.questions + questions + authors.questions.values)
    }

    /** The update that made the board [updated] and has left [open] what only a person can say, with how the board matches now. */
    @OptIn(ChangesWhatWasTaken::class)
    private fun done(updated: Board, open: List<Question>): BoardUpdate {
        val isKnown = board.taken.isKnown || (!log.hasLeft && open.all { it is Question.OtherFootprint || it is Question.Merged })
        val stillOff = takenOff.filterKeys { path -> path !in leavesOut && design.part(path) != null }
        val taken = authors.takenOf(updated, stillOff, isKnown, plan::now)
        val notes = if (board.taken.isKnown) log.notes else log.notes.map { if (it.change == null) it else it.withoutAuthor() }
        return BoardUpdate(
            updated.withTaken(taken),
            notes,
            added.map { it.footprint.id },
            open,
            authors.ofBoard.values.toList(),
            leavesOut,
            plan.renames(),
        )
    }

    /** The footprint of [slot] as the board has it, or null for a new one. */
    private fun wasOf(slot: Slot): Footprint? = slot.handle?.let { board.items[it] as Footprint }

    /** Brings the footprints of [part] up to date. */
    private fun update(part: DesignPart, ofPart: PartSlots) {
        if (part.footprint.isLegacy) {
            log.warn(
                "Warning: ${part.reference} footprint '${part.footprint}' is missing a library name. Use the full " +
                    "'Library:Footprint' format to avoid repeated update notifications.",
            )
        }
        for (slot in ofPart.all) {
            log.within(slot.adding) {
                slot.footprint = updates.updated(slot.footprint, wasOf(slot), part)
                if (options.updatesGroups) groups.put(slot.footprint, design.groupOf(part))
            }
        }
        if (!part.footprint.isEmpty) VariantUpdate(part, ofPart.all, ofPart.base, options, log).run()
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
        val base = part.footprint.let { if (it.isEmpty) candidates.firstOrNull() else take(it) }?.settled()
            ?: leftOver()?.also { exchange(it, part) }
            ?: if (!part.footprint.isEmpty || wanted.isEmpty()) new(part, part.footprint) else null
        base?.let(used::add)
        val others = wanted.filterNot { isSameFootprint(it, part.footprint) || isSameFootprint(part.footprint, it) }
            .mapNotNull { id -> (take(id) ?: new(part, id))?.also(used::add) }
        return PartSlots(base, others)
    }

    /** Whether a footprint for [part] may come. A person may have taken it off the board, or it may be that of a part which is gone. */
    private fun isToAdd(part: DesignPart): Boolean {
        if (options.overridesBoard) return true
        if (part.reference.uppercase() in leftReferences) return false
        val path = part.paths.find { it in takenOff } ?: return true
        val question = Question.TakenOff(path, part.reference)
        when (given.answers[question.id]) {
            Answer.PutBack -> return true
            Answer.LeaveOut -> leavesOut += part.paths
            else -> questions += question
        }
        return false
    }

    private fun new(part: DesignPart, id: LibraryId): Slot? = if (isToAdd(part)) add(part, id) else null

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

    /** Whether the footprint of [slot] is to give way to that of [part], and was not chosen on the board. */
    private fun isExchanged(slot: Slot, part: DesignPart): Boolean = options.exchangesFootprints && (
        part.footprint.isEmpty ||
            authors.isForSchematic(slot.footprint, Fact.FOOTPRINT, part.footprint, { isSameFootprint(it, part.footprint) })
        )

    private fun Slot.settled(): Slot = also { authors.settle(footprint, Fact.FOOTPRINT) }

    private fun exchange(slot: Slot, part: DesignPart) {
        if (!isExchanged(slot, part)) return
        val footprint = slot.footprint
        if (part.footprint.isEmpty) return log.fail("Cannot update ${part.reference} (no footprint assigned).")
        val new = load(part.footprint) ?: return log.fail("Cannot update ${part.reference} (footprint '${part.footprint}' not found).")
        val change = "${footprint.reference} footprint from '${footprint.source}' to '${part.footprint}'"
        val isKept = footprint.isLocked && !options.changesLockedFootprints
        if (isKept) log.warn("Could not change $change (footprint is locked).")
        if (isKept || !log.wants(footprint.change(Kind.FOOTPRINT), "Changed $change.")) return
        log.mark(footprint.change(Kind.FOOTPRINT), ChangeEffect.TAKES_OFF)
        authors.settle(footprint, Fact.FOOTPRINT)
        slot.handle?.let(exchanged::add)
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
    private fun unused(lacking: List<DesignPart>): Set<Slot> {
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
                log.mark(footprint.change(Kind.REMOVE_PART), ChangeEffect.TAKES_OFF)
            } else {
                if (part == null && isAsked(footprint)) questions += partGone(footprint, lacking)
                slot.footprint = withWholeNets(footprint)
            }
        }
        return removed
    }

    /** Whether a person has to say what becomes of [footprint], whose part is gone. */
    private fun isAsked(footprint: Footprint): Boolean = Footprint.Attribute.BOARD_ONLY !in footprint &&
        (!options.removesUnusedFootprints || (footprint.isLocked && !options.changesLockedFootprints))

    /** Whether a person has said that [footprint] is not that of a part like it. */
    private fun isAnother(footprint: Footprint) =
        given.answers[QuestionId(QuestionId.Kind.PART_GONE, footprint.id.toString())] == Answer.IsAnother

    private fun partGone(footprint: Footprint, lacking: List<DesignPart>): Question {
        val like = lacking.filter { !isAnother(footprint) }.map { part ->
            LikePart(
                part.path,
                part.reference,
                part.reference.equals(footprint.reference, ignoreCase = true),
                part.value(null) == footprint.value,
                isSameFootprint(footprint.source, part.footprint),
            )
        }.filter { it.sameReference || (it.sameValue && it.sameFootprint) }.sortedByDescending { it.sameReference }
        return footprint.run { Question.PartGone(id, reference, value, source, isLocked, like) }
    }

    /** A footprint that no part is for, with its pads on the nets that theirs are one with now. */
    private fun withWholeNets(footprint: Footprint): Footprint {
        var isChanged = false
        val pads = footprint.pads.map { pad ->
            val net = plan.now(pad.net)
            if (net == pad.net) return@map pad
            log.did("Reconnected ${footprint.reference} pin ${pad.number} from ${board.nets.name(pad.net)} to ${log.nets.name(net)}.")
            isChanged = true
            pad.copy(net = net)
        }
        return if (isChanged) footprint.copy(pads = pads) else footprint
    }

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
