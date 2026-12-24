package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardDrawing
import dittotrace.board.BoardItem
import dittotrace.board.BoardLayers
import dittotrace.board.Constraint
import dittotrace.board.DrillMap
import dittotrace.board.Footprint
import dittotrace.board.FootprintField
import dittotrace.board.GeneratedTable
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.LayerChange
import dittotrace.board.NetItem
import dittotrace.board.Nets
import dittotrace.board.Zone
import dittotrace.board.find
import dittotrace.board.onNet
import dittotrace.board.relayered
import dittotrace.board.renewed
import dittotrace.board.uniqueZoneName
import dittotrace.board.withMembers
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.model.compareNatural
import dittotrace.model.referencePrefix
import kotlin.random.Random

/** The items [ids] with the members of groups among them and the constraints that are only about them, as a board of its own. */
fun Board.piece(ids: Collection<Uuid>): Board {
    val chosen = withMembers(ids).filter { items[it] !is Constraint }.sorted().map { items[it] }
    val inside = chosen.flatMapTo(HashSet()) { it.ownIds() }
    val kept = keptWith(chosen, inside)
    val held = all<Constraint>().filter { constraint -> constraint.members.isNotEmpty() && constraint.members.all { it.id in inside } }
    val used = kept.flatMapTo(HashSet()) { it.nets() }
    return copy(items = Table.of(kept + held), nets = nets.only(used))
}

private fun Nets.only(used: Set<Int>): Nets {
    val others = ArrayList<Int>()
    table.forEach { handle, _ -> if (handle !in used) others += handle }
    return edited { others.forEach(::remove) }
}

private fun BoardItem.nets(): List<Int> = when (this) {
    is NetItem -> listOf(net)
    is Footprint -> pads.map { it.net } + zones.map { it.net } + drawings.filterIsInstance<NetItem>().map { it.net }
    else -> emptyList()
}

/** The [items] without the members of groups that are not [inside], and without groups that are empty then. */
private fun keptWith(items: List<BoardItem>, inside: Set<Uuid>): List<BoardItem> {
    val byId = items.associateBy { it.id }
    val empty = HashSet<Uuid>()
    val isKept = HashMap<Uuid, Boolean>()
    fun keeps(id: Uuid): Boolean = isKept.getOrPut(id) {
        isKept[id] = false
        val item = byId[id]
        id in inside && (item !is Group || item.members.any(::keeps))
    }
    items.filterIsInstance<Group>().filterNotTo(HashSet()) { keeps(it.id) }.mapTo(empty) { it.id }
    fun List<Uuid>.kept() = filter { it in inside && it !in empty }
    return items.filter { it.id !in empty }.map { item ->
        when (item) {
            is Group -> item.copy(members = item.members.kept())
            is Generator -> item.copy(members = item.members.kept())
            else -> item
        }
    }
}

/** The ids of this item and of all that is in it. Those that it only names are not among them. */
private fun BoardItem.ownIds(): Set<Uuid> = when (this) {
    is Group, is Generator, is Constraint -> setOf(id)
    is Zone -> setOfNotNull(id, rule?.repetition?.link)
    else -> HashSet<Uuid>().also { ids -> renewed { id -> id.also(ids::add) } }
}

/** What becomes of the references of footprints that are pasted. */
enum class PastedReferences { KEEP, CLEAR, RENUMBER }

/** How a piece is pasted. */
data class Pasting(
    val references: PastedReferences = PastedReferences.KEEP,
    /** Whether what is pasted is on the nets of the same names, or on none. */
    val keepsNets: Boolean = true,
    /** Whether pasted footprints still belong to their symbols. */
    val keepsOrigins: Boolean = false,
    /** Which layers of the board take the place of those of the piece, where they are others. */
    val layers: Map<Layer, Layer> = emptyMap(),
    /** Whether the board gets the layers of the piece that it does not have. What is on those is left out where not. */
    val addsLayers: Boolean = false,
)

/** A [board] with a piece pasted. [ids] names the new items by the old ones, and [left] is what the board has no layer for. */
class Pasted(val board: Board, val ids: Map<Uuid, Uuid>, val left: Set<Uuid>)

/** This board with all of [piece] in it under new ids. */
fun Board.withPasted(piece: Board, random: Random, pasting: Pasting = Pasting()): Pasted {
    val target = if (pasting.addsLayers) withLayersOf(piece, pasting.layers) else this
    val onBoard: LayerChange = { layer -> (pasting.layers[layer] ?: layer).takeIf { it in target.layers.enabled } }
    val inFootprints: LayerChange = { layer -> (pasting.layers[layer] ?: layer).takeIf { it != Layer.UNDEFINED } }
    val left = LinkedHashSet<Uuid>()
    val fitting = ArrayList<BoardItem>()
    piece.items.forEach { _, item ->
        val fitted = item.relayered(if (item is Footprint) inFootprints else onBoard)
        if (fitted == null) left += item.id else fitting += fitted
    }
    val inside = fitting.flatMapTo(HashSet()) { it.ownIds() }
    val kept = keptWith(fitting, inside).filter { item -> item !is Constraint || item.members.all { it.id in inside } }
    val ids = HashMap<Uuid, Uuid>()
    val renewed = kept.map { item -> item.renewed { id -> if (id in inside) ids.getOrPut(id) { Uuid.random(random) } else id } }
    val nets = target.nets.edited { if (pasting.keepsNets) piece.nets.table.forEach { _, net -> named(net.name) } }
    val names = target.all<Zone>().mapTo(HashSet()) { it.name }
    val finished = renewed.map { item ->
        val connected = item.onNets { net -> if (pasting.keepsNets) nets.find(piece.nets.name(net)) ?: Nets.NONE else Nets.NONE }
        when (connected) {
            is Zone -> connected.copy(name = uniqueZoneName(connected.name, names::contains).also(names::add))
            is Footprint -> if (pasting.keepsOrigins) connected else connected.copy(origin = connected.origin.copy(path = UuidPath()))
            else -> connected
        }
    }
    val numbered = when (pasting.references) {
        PastedReferences.KEEP -> finished
        PastedReferences.CLEAR -> finished.map { if (it is Footprint) it.withReference(NO_REFERENCE) else it }
        PastedReferences.RENUMBER -> renumbered(finished, target.all<Footprint>().mapTo(HashSet()) { it.reference })
    }
    return Pasted(target.copy(nets = nets).edited { numbered.forEach(::add) }, ids, left)
}

private const val NO_REFERENCE = "REF**"

private fun BoardItem.onNets(change: (Int) -> Int): BoardItem = when (this) {
    is Footprint -> copy(
        pads = pads.map { it.copy(net = change(it.net)) },
        zones = zones.map { it.copy(net = change(it.net)) },
        drawings = drawings.map { if (it is NetItem) it.onNet(change(it.net)) as BoardDrawing else it },
    )
    is NetItem -> onNet(change(net))
    else -> this
}

private fun Footprint.withReference(reference: String): Footprint =
    copy(fields = fields.map { if (it.name == FootprintField.REFERENCE) it.withValue(reference) else it })

/** The footprints among [items] with the next higher numbers that are free where their references are [taken]. */
private fun renumbered(items: List<BoardItem>, taken: MutableSet<String>): List<BoardItem> {
    val order = Comparator<Footprint> { a, b -> compareNatural(a.reference, b.reference, ignoreCase = true) }
        .thenByDescending { it.at.y }.thenBy { it.at.x }.thenBy { it.id }
    val references = items.filterIsInstance<Footprint>().sortedWith(order).associate { footprint ->
        val prefix = referencePrefix(footprint.reference)
        val number = footprint.reference.drop(prefix.length).toIntOrNull() ?: 0
        val free = generateSequence(number + 1) { it + 1 }.map { prefix + it }
        val reference = footprint.reference.takeIf { it !in taken } ?: free.first { it !in taken }
        footprint.id to reference.also(taken::add)
    }
    return items.map { if (it is Footprint) it.withReference(references.getValue(it.id)) else it }
}

/** This board with the layers of [piece] that it lacks, where [change] says that others take their place. Its stack grows by them. */
private fun Board.withLayersOf(piece: Board, change: Map<Layer, Layer>): Board {
    val new = piece.layers.enabled.map { it to (change[it] ?: it) }.filter { (_, own) -> own != Layer.UNDEFINED && own !in layers.enabled }
    if (new.isEmpty()) return this
    val inner = new.map { it.second }.filter { it.isInnerCopper }
    val copper = maxOf(layers.copperCount, inner.maxOfOrNull { it.copperOrdinal + 2 } ?: 0)
    val enabled = layers.enabled or LayerSet.of(new.map { it.second }) or LayerSet.copper(copper)
    val grown = layers.copy(
        enabled = enabled,
        names = layers.names + new.mapNotNull { (from, own) -> piece.layers.names[from]?.let { own to it } },
        uses = layers.uses + new.mapNotNull { (from, own) -> piece.layers.uses[from]?.let { own to it } },
    )
    return copy(layers = grown, setup = setup.copy(stackup = setup.stackup?.fittedTo(enabled, setup.thickness)))
}

/**
 * For each layer of [other] the one of these that has its name, or else the same one. Null where nothing needs to be asked,
 * because these have all layers of [other] under the same names.
 */
fun BoardLayers.matching(other: BoardLayers): Map<Layer, Layer>? {
    val differs = other.enabled.any { it !in enabled || (other.names[it] ?: name(it)) != name(it) }
    if (!differs) return null
    val byName = enabled.associateBy(::name)
    return other.enabled.associateWith { byName[other.name(it)] ?: it }
}

/**
 * This board with copies of the items [ids] in the same places, in the groups where those are. Tables and maps that are made from
 * the board are not copied, as a second one says nothing new.
 */
fun Board.withCopies(ids: Collection<Uuid>, random: Random): Pasted {
    val piece = piece(ids.filter { id -> handles[id]?.let { items[it].isCopied } == true }).let { piece ->
        val made = HashSet<Int>()
        piece.items.forEach { handle, item -> if (!item.isCopied) made += handle }
        if (made.isEmpty()) piece else piece.edited { made.forEach(::remove) }
    }
    val pasted = withPasted(piece, random, Pasting(keepsOrigins = true))
    val groups = ArrayList<Pair<Int, Group>>()
    items.forEach { handle, item -> if (item is Group && item.id !in pasted.ids) groups += handle to item }
    return Pasted(
        pasted.board.edited {
            for ((handle, group) in groups) {
                val added = group.members.mapNotNull(pasted.ids::get)
                if (added.isNotEmpty()) set(handle, group.copy(members = group.members + added))
            }
        },
        pasted.ids,
        pasted.left,
    )
}

private val BoardItem.isCopied: Boolean get() = this !is GeneratedTable && this !is DrillMap
