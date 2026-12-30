package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.Generator
import dittotrace.board.NetItem
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.Track
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.connectivity.Node
import dittotrace.board.connectivity.pieces
import dittotrace.board.sync.ChangeId.Kind
import dittotrace.model.Uuid
import dittotrace.model.UuidPath

/** A footprint of a part: the one that the board has, if it is not new, and what it is to be now. Only the first says where the pins are. */
internal class LinkedFootprint(val part: DesignPart, val isFirst: Boolean, val old: Footprint?, val new: Footprint)

/** Whether the copper of this is on a net that the board gives it and not a part. */
internal fun isCopperOfNet(item: Any): Boolean = when (item) {
    is Track, is Via, is BoardShape -> item.net != Nets.NONE
    is Zone -> item.isOnCopper && item.rule == null && item.net != Nets.NONE
    else -> false
}

/** What the nets of [board] are called in its schematic by their [fates]. */
internal class NetNames(private val board: Board, private val fates: NetFates) {
    /** What the schematic calls [net] now; "" where that is none, or only says that a pin is open. */
    fun successor(net: Int): String = if (net == Nets.NONE || net in fates.open.before) "" else fates.heirs[net] ?: board.nets.name(net)

    /** [name] of the schematic, or "" where it only says that a pin is open. */
    fun plain(name: String): String = if (name in fates.open.now) "" else name

    /** Whether pins that were on the nets [then] and are on those [now] are where they were, by the schematic. */
    fun isSame(then: List<String>, now: List<String>): Boolean = then.map { name ->
        val net = board.nets.find(name)
        when {
            net != null -> successor(net)
            name.substringAfterLast('/').startsWith(OPEN) -> ""
            else -> name
        }
    } == now.map(::plain)
}

/**
 * Which net of the board each pin goes to. A net is known by its pins, so what is on it stays on it whatever it is called now. Names
 * are looked at only to call a net by what the schematic has for it, and none is given away while another net still has it.
 */
internal class NetPlan(
    private val given: AnsweredBoard,
    private val log: UpdateLog,
    private val authors: Authors,
    private val linked: List<LinkedFootprint>,
    private val connectivity: Lazy<Connectivity>,
) {
    private val board = given.board
    private val copper: Map<Int, Int> = HashMap<Int, Int>().also { map ->
        board.items.forEach { _, item -> if (isCopperOfNet(item)) (item as NetItem).net.let { map[it] = (map[it] ?: 0) + 1 } }
    }

    /** All nets that the schematic has. */
    private var names: Set<String> = emptySet()

    /** The names of the nets that pins of a net of the board go to. */
    private val goals = HashMap<Int, MutableSet<String>>()
    private val loose = HashMap<Int, List<Uuid>>()

    /** The net that the schematic has for the pads of a footprint of one number. */
    private val goalsOfPads: Map<Pair<Uuid, String>, String> by lazy(LazyThreadSafetyMode.NONE) {
        linked.filter { it.old != null }.flatMap { footprint ->
            val pads = footprint.new.pads
            footprint.new.wantedNets(footprint.part).mapIndexedNotNull { at, name ->
                name?.let { (footprint.new.id to pads[at].number) to it }
            }
        }.toMap()
    }
    private val fates: NetFates = run {
        val taken = HashMap<PinKey, Int?>()
        val wanted = HashMap<PinKey, String?>()
        fun take(path: UuidPath, footprint: Footprint, names: Map<String, Set<String?>> = emptyMap()) {
            val nets = footprint.pads.map { pad ->
                val net = if (authors.isByHand(footprint, pad, names[pad.number])) authors.netThen(footprint, pad) else pad.net
                net.takeIf { it != Nets.NONE }
            }
            taken.collect(path, footprint, nets)
        }
        for (footprint in linked.filter { it.isFirst }) {
            footprint.old?.let { old ->
                // Only pads that were put elsewhere by hand are told apart by what the schematic wants.
                val names = if (authors.hasChanged(old)) old.wantedNets(footprint.part) else emptyList()
                val byNumber = names.indices.groupBy({ old.pads[it].number }) { names[it] }
                take(footprint.part.path, old, byNumber.mapValues { it.value.toSet() })
            }
            wanted.collect(footprint.part.path, footprint.new, footprint.new.wantedNets(footprint.part))
        }
        val ofParts = linked.mapNotNullTo(HashSet()) { it.old?.id }
        // Pins of parts that are gone are on nothing now, but show that their nets had more than one pin.
        board.items.forEach { _, item ->
            if (item is Footprint && item.id !in ofParts && Footprint.Attribute.BOARD_ONLY !in item) take(UuidPath(listOf(item.id)), item)
        }
        names = log.design.nets + wanted.values.filterNotNull()
        // A net that only the board has put pins on is its own. The schematic can have one of that name, and with no copper it is that.
        val ofPins = taken.values.toHashSet()
        val onlyByHand = authors.byHand.filterTo(HashSet()) { it !in ofPins }
        val meant = onlyByHand.filter { it !in copper && board.nets.name(it) in names }.associateWith { board.nets.name(it) }
        val known = meant + given.nets
        val nets = board.nets.table.handles.filter { it != Nets.NONE }.map { net ->
            val isOwn = (board.nets[net].isOwn && !isEmpty(net)) ||
                (net in onlyByHand && net !in known)
            BoardNet(net, board.nets.name(net), isOwn, copperCount = copper[net] ?: 0) { looseOn(net).isNotEmpty() }
        }
        for ((pin, net) in taken) if (net != null) wanted[pin]?.let { goals.getOrPut(net) { LinkedHashSet() } += it }
        netFates(nets, taken.filterValues { it != null }.mapValues { checkNotNull(it.value) }, wanted, names, known)
    }

    val calls = NetNames(board, fates)

    /** The nets that go on under another name, and those that are one with another from now on, by the change that says so. */
    private val renamed: Map<Int, ChangeId>
    private val merged: Map<Int, ChangeId>
    private val added = HashMap<String, Int>()

    /** Names that a net is to have and cannot yet, as an old one has them. */
    private val held = LinkedHashSet<String>()

    /**
     * Nets whose pins stay for now: those of which only a person can say what becomes of their copper, and those of which one pin
     * cannot go where it is to be. What is on a pin that was open goes along with it. The pins show which net it is, so that it is the same again when its wires are drawn again.
     */
    private val waiting: MutableSet<Int> = (
        fates.left.filter {
            it in copper && it !in fates.open.before
        } + fates.doubts.filter { it !is NetDoubt.OwnName }.map { it.net }
        ).toHashSet()

    init {
        fun change(net: Int, name: String) = ChangeId(Kind.NET, board.nets.name(net), name)
        val (merging, going) = fates.heirs.entries.partition { it.key in fates.merged }
        merged = merging.map { (net, name) -> net to change(net, name) }
            .filter { (net, change) -> isSaidToBe(net, change.detail) || log.isChosen(change) }.toMap()
        val names = HashMap<Int, String>()
        for ((net, name) in going) {
            if (board.nets.name(net) == name) continue
            if (net in given.nets || log.isChosen(change(net, name))) names[net] = name else log.hasLeft = true
        }
        val emptied = emptied(linked)
        do {
            // Whoever keeps a name has it, and one that has to wait keeps its own.
            val gone = merged.keys + emptied - waiting
            val taken = board.nets.table.handles.filter { it !in gone && it !in names }.mapTo(HashSet()) { board.nets.name(it) }
            val late = names.filterValues { it in taken }
            names -= late.keys
            held += late.values
            val stuck = goals.filter { (net, goals) ->
                net !in waiting && !board.nets[net].isOwn && goals.any { it != fates.heirs[net] && it !in fates.handles && it in taken }
            }
            waiting += stuck.keys
            stuck.values.forEach { goals -> goals.filterTo(held) { it !in fates.handles && it in taken } }
        } while (late.isNotEmpty() || stuck.isNotEmpty())
        val gone = merged.keys + emptied - waiting
        log.changeNets(gone, names)
        renamed = names.mapValues { (net, name) -> change(net, name) }
    }

    /** The nets that the schematic no longer has and that nothing is on any more. */
    private fun emptied(linked: List<LinkedFootprint>): Set<Int> {
        // A pin that was put on a net by hand stays with the name of that where there is nothing else on it.
        val used = HashSet(copper.keys + authors.byHand.filter { board.nets.name(it) !in names })
        val ofParts = linked.mapNotNullTo(HashSet()) { it.old?.id }
        board.items.forEach { _, item ->
            when (item) {
                is NetItem -> used += item.net
                is Generator -> item.withNets { name -> name.also { board.nets.find(it)?.let(used::add) } }
                is Footprint -> if (item.id !in ofParts) item.pads.mapTo(used) { it.net }
                else -> Unit
            }
        }
        for (footprint in linked) {
            for (pad in footprint.new.pads) if (!log.isChosen(footprint.new.change(Kind.NET, pad.number))) used += pad.net
        }
        return fates.left.filterTo(HashSet()) { it !in used }
    }

    /** Whether nothing at all is on [net]. */
    private fun isEmpty(net: Int): Boolean {
        if (net in copper) return false
        val name = board.nets.name(net)
        var isEmpty = true
        board.items.forEach { _, item ->
            when (item) {
                is Footprint -> if (item.pads.any { it.net == net }) isEmpty = false
                is Generator -> item.withNets { it.also { if (it == name) isEmpty = false } }
                else -> Unit
            }
        }
        return isEmpty
    }

    /**
     * What is on [net] that goes by which net it is: tracks and vias that no pad holds, areas that do not reach pads of just one net of the
     * schematic, and what is drawn by the name of its net.
     */
    private fun looseOn(net: Int): List<Uuid> = loose.getOrPut(net) {
        val name = board.nets.name(net)
        val tracks = ArrayList<Int>()
        val found = ArrayList<Uuid>()
        board.items.forEach { handle, item ->
            when {
                item is Generator -> item.withNets { it.also { if (it == name) found += item.id } }
                !isCopperOfNet(item) || (item as NetItem).net != net -> Unit
                item is Zone -> if (goalsOfPadsIn(handle, net).size != 1) found += item.id
                else -> tracks += handle
            }
        }
        val free = connectivity.value.pieces(tracks).filter { piece -> piece.none { it is Node.PadNode } }
        free.flatMapTo(found) { piece -> piece.filter { it.net == net }.map { board.items[it.key.handle].id } }
        found.distinct()
    }

    /** The nets that the schematic has for the pads that the area under [handle] reaches on its [net]. */
    private fun goalsOfPadsIn(handle: Int, net: Int): Set<String> {
        val joined = connectivity.value
        val islands = joined.nodesOfItem(handle).filterNot { (it as Node.Island).isThieving }
        return islands.flatMap(joined::neighbours).filterIsInstance<Node.PadNode>().filter { it.net == net }
            .mapNotNullTo(HashSet()) { goalsOfPads[(board.items[it.key.handle] as Footprint).id to it.pad.pad.number] }
    }

    /** What the plan says for a pad. */
    sealed interface Way {
        /** It stays on its net. That goes on under another name where there is a [change]. */
        class Stay(val change: ChangeId?) : Way

        /** All of its net goes to [net] with it, which [hasCopper] or only pads. */
        class Merge(val net: Int, val change: ChangeId, val hasCopper: Boolean) : Way

        /** It leaves its net for another, which can be new. */
        class Go(val net: () -> Int) : Way

        /** It is to go to a net that cannot be there yet. */
        data object Wait : Way
    }

    /** What to do with a pad on the net [old] that is to be on the one called [name]. */
    fun way(old: Int, name: String): Way {
        val known = fates.handles[name]
        if (old != Nets.NONE && fates.heirs[old] == name) {
            val change = merged[old]
            return if (known != null && change != null) Way.Merge(known, change, old in copper) else Way.Stay(renamed[old])
        }
        val net = known ?: added[name]
        return when {
            old in waiting -> Way.Wait
            net != null -> Way.Go { net }
            log.nets.find(name) == null -> Way.Go { added.getOrPut(name) { log.addNet(name) } }
            else -> Way.Wait.also { held += name }
        }
    }

    /** The nets that are called otherwise from now on. */
    fun renames(): List<NetRename> =
        renamed.keys.map { board.nets.name(it).let { old -> NetRename(old, log.nets.name(it), isNameUsed = old in names) } }

    /** Whether [net] is one with the net called [name] by what a person has said, of itself or of the other one. */
    private fun isSaidToBe(net: Int, name: String): Boolean = net in given.nets || name in given.nets.values

    /** What a person has to say of the nets of the board, which stay as they are until then. */
    fun questions(): List<Question> {
        val left = fates.left.filter { it in copper && it !in fates.open.before }.map { net ->
            Question.CopperLeft(board.nets.name(net), board.copperOn(net), padsOf(net), board.nets.name(net) in names)
        }
        val joined = fates.merged.keys.filter { it in copper && !isSaidToBe(it, fates.heirs.getValue(it)) }.map { net ->
            val name = board.nets.name(net)
            val into = fates.heirs.getValue(net)
            Question.Merged(ChangeId(Kind.NET, name, into), name, into, board.copperOn(net))
        }.filter { given.answers[it.id] != Answer.Schematic }
        return left.sortedBy { it.net } + joined.sortedBy { it.net } + fates.doubts.map { doubt ->
            val copper = board.copperOn(doubt.net)
            val name = board.nets.name(doubt.net)
            when (doubt) {
                is NetDoubt.Split -> Question.Split(name, doubt.successors, copper, looseOn(doubt.net))
                is NetDoubt.SameName -> Question.SameName(name, copper)
                is NetDoubt.OwnName -> Question.OwnName(name, copper)
            }
        }.sortedBy { "${it.id}" }
    }

    /** The pads that are on [net] of the board, with the nets that the schematic has them on. */
    private fun padsOf(net: Int): List<PadOfNet> = linked.flatMap { footprint ->
        val names = footprint.new.wantedNets(footprint.part)
        footprint.old?.pads.orEmpty().filter { it.net == net }.map { pad ->
            val now = footprint.new.pads.indexOfFirst { it.number == pad.number }
            PadOfNet(footprint.new.id, footprint.part.reference, pad.number, names.getOrNull(now).orEmpty())
        }
    }.distinct()

    /** The net that is to be called [name], or null where the board does not have it. */
    fun netCalled(name: String): Int? = log.nets.find(name)?.takeIf(::isKnown)

    /** The net that all on [net] is on now, by handle. */
    fun now(net: Int): Int = if (net in merged) fates.merged.getValue(net) else net

    /** What the net called [name] is called now. */
    fun now(name: String): String = board.nets.find(name)?.let { log.nets.name(now(it)) } ?: name

    /** The net that a pad on [net] stays on which was put there by hand. */
    fun nowByHand(net: Int): Int {
        val now = now(net)
        if (log.nets.table.find(now) != null) return now
        val name = board.nets.name(net)
        return log.nets.find(name) ?: added.getOrPut(name) { log.addNet(name) }
    }

    /** Whether being on [net] is being on none. */
    fun isOpen(net: Int): Boolean = net == Nets.NONE || log.nets.name(net) in fates.open.now

    /** Whether the schematic still has [net]. */
    fun isKnown(net: Int): Boolean = net == Nets.NONE || net in fates.heirs || net in added.values || net in fates.merged.values

    /** Says what is left of old nets on [updated], and what waits for it. */
    fun tellLeftovers(updated: Board) {
        for (net in fates.left + fates.doubts.map { it.net }) {
            val left = updated.copperOn(net)
            if (left.isEmpty) continue
            val copper = "Tracks: ${left.tracks}, vias: ${left.vias}, areas: ${left.areas}"
            log.warn("Net ${log.nets.name(net)} is no longer the same in the schematic. $copper stay as they are, and so do its pins.")
        }
        for (name in held) log.warn("The net to be called $name has to wait, as an old net still has that name.")
    }
}

/** What the names of nets start with that only say of a pin that it is open. */
private const val OPEN = "unconnected-("

/** The copper on [net], without that of parts. */
internal fun Board.copperOn(net: Int): CopperCount {
    var tracks = 0
    var vias = 0
    var areas = 0
    items.forEach { _, item ->
        if (!isCopperOfNet(item) || (item as NetItem).net != net) return@forEach
        when (item) {
            is Via -> vias++
            is Zone -> areas++
            else -> tracks++
        }
    }
    return CopperCount(tracks, vias, areas)
}

/** Notes the pins of [footprint], of the part at [path], with what each of its pads is on by [nets]. */
private fun <T> MutableMap<PinKey, T>.collect(path: UuidPath, footprint: Footprint, nets: List<T>) {
    val pads = footprint.pads
    val ofNumber = HashMap<String, LinkedHashSet<T>>()
    for (i in pads.indices.sortedBy { pads[it].id }) {
        if (pads[i].number.isNotEmpty() &&
            pads[i].layers.copper.isNotEmpty()
        ) {
            ofNumber.getOrPut(pads[i].number) { LinkedHashSet() } += nets[i]
        }
    }
    for ((number, its) in ofNumber) its.forEachIndexed { i, net -> this[PinKey(path, number, i)] = net }
}

/** The net that each pad of this is to be on as [part] says, by name. */
internal fun Footprint.wantedNets(part: DesignPart): List<String?> {
    val names = arrayOfNulls<String>(pads.size)
    val open = HashSet<String>()
    // In the order of their ids, so that pads of one pin that is left open get the same nets each time.
    for (i in pads.indices.sortedBy { pads[it].id }) {
        val pin = part.pin(pads[i].number)?.takeIf { pads[i].layers.copper.isNotEmpty() } ?: continue
        val isLeftOpen = pads[i].copy(pinType = pin.type).isLeftOpen
        names[i] = if (isLeftOpen) openNet(pin.net, part.design, open) else pin.net
    }
    return names.asList()
}

/** A net for one more pad of a pin that is left open, since such pads are not to be joined to each other. */
private fun openNet(net: String, all: Set<String>, taken: MutableSet<String>): String {
    var name = net
    var i = 1
    while (!taken.add(name) || (name != net && name in all)) name = "${net}_${i++}"
    return name
}
