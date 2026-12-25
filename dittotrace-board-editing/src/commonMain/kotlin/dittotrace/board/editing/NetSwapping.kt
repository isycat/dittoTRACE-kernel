package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.NetItem
import dittotrace.board.Pad
import dittotrace.board.PartUnit
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.connectivity.Node
import dittotrace.board.find
import dittotrace.board.itemAt
import dittotrace.board.onNet
import dittotrace.board.replace

/** What came of letting pads swap their nets. */
sealed interface NetSwap {
    /** The [board] after it. The pads [others] are joined to the swapped ones without being among them. */
    data class Done(val board: Board, val others: List<ItemKey>) : NetSwap

    /** Two of the pads are joined by copper, so that it would have to be on two nets. */
    data object Conflict : NetSwap

    data class Locked(val items: List<ItemKey>) : NetSwap
}

/**
 * Lets each of [pads] have the net of the next, and the last that of the first. The tracks, vias and shapes that are joined to a pad go
 * with it; other pads that it is joined to only where [withOthers] says so.
 */
fun Connectivity.withPadNetsSwapped(pads: List<ItemKey>, withOthers: Boolean = false, overridesLocks: Boolean = false): NetSwap =
    withNetsOf(pads.zip(pads.drop(1) + pads.take(1)).toMap(), withOthers, overridesLocks)

/**
 * Lets each of the [units] of the footprint at [handle] have the nets of the next, pin by pin, and the last those of the first. Null
 * where they are not alike or the footprint lacks a pad of one.
 */
fun Connectivity.withGateNetsSwapped(
    handle: Int,
    units: List<PartUnit>,
    withOthers: Boolean = false,
    overridesLocks: Boolean = false,
): NetSwap? {
    val footprint = board.items.find(handle) as? Footprint ?: return null
    val pads = units.map { unit ->
        unit.pins.map { pin -> footprint.pads.indexOfFirst { it.number == pin }.takeIf { it >= 0 } ?: return null }
    }
    if (pads.map { it.size }.distinct().size != 1) return null
    val rows = pads.zip(pads.drop(1) + pads.take(1))
    fun key(pad: Int) = ItemKey(handle, ItemKey.Part.PAD, pad)
    return withNetsOf(
        rows.flatMap { (from, to) ->
            from.zip(to)
        }.associate { (from, to) -> key(from) to key(to) },
        withOthers,
        overridesLocks,
    )
}

/** Lets each pad that is a key of [sources] have the net that the pad it leads to has now. */
private fun Connectivity.withNetsOf(sources: Map<ItemKey, ItemKey>, withOthers: Boolean, overridesLocks: Boolean): NetSwap {
    fun netOf(key: ItemKey) = (board.items.find(key) as Pad).net
    val nets = LinkedHashMap<ItemKey, Int>()
    for ((pad, source) in sources) nets[pad] = netOf(source)
    val others = LinkedHashSet<ItemKey>()
    for ((pad, source) in sources) {
        val net = netOf(source)
        for (key in copperOf(pad)) {
            if (nets.getOrPut(key) { net } != net) return NetSwap.Conflict
            if (key !in sources && board.items.find(key) is Pad) others += key
        }
    }
    if (!withOthers) nets -= others
    val changes = nets.filter { (key, net) -> (board.items.find(key) as NetItem).net != net }
    val locked = changes.keys.filter { board.items.find(it)?.isLocked == true }
    if (locked.isNotEmpty() && !overridesLocks) return NetSwap.Locked(locked)
    val changed = board.edited { for ((key, net) in changes) replace(key, (itemAt(key) as NetItem).onNet(net)) }
    return NetSwap.Done(changed, others.toList())
}

/** The pads, tracks, vias and shapes on the net of [pad] that it is joined to other than by zones. */
private fun Connectivity.copperOf(pad: ItemKey): Set<ItemKey> {
    val open = ArrayDeque(nodes(pad))
    val seen = HashSet(open)
    while (open.isNotEmpty()) {
        val node = open.removeFirst()
        for (next in neighbours(node)) if (next !is Node.Island && next.net == node.net && seen.add(next)) open += next
    }
    return seen.mapTo(LinkedHashSet()) { it.key }
}
