package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Footprint
import dittotrace.board.Generator
import dittotrace.board.NetItem
import dittotrace.board.Nets
import dittotrace.board.Pad
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.connectivity.Node
import dittotrace.board.connectivity.pieces
import dittotrace.board.onNet
import dittotrace.model.Uuid

/** The board [old] with all but its parts on the nets that these are on now. Copper goes with a net as a whole, or else with the pads it touches. */
internal class CopperUpdate(
    private val old: Board,
    private val plan: NetPlan,
    private val log: UpdateLog,
    private val before: Lazy<Connectivity>,
) {
    /** [board], whose parts are up to date, with the rest following them. */
    fun updated(board: Board): Board {
        val whole = board.edited {
            board.items.forEach { handle, item -> if (item !is Footprint) withWholeNets(item).let { if (it !== item) set(handle, it) } }
        }
        val pads = PadMoves(whole)
        if (pads.left.isEmpty()) return whole
        val moved = areasMoved(whole, pads) + tracksMoved(whole, pads)
        return if (moved.isEmpty()) whole else whole.edited { for ((handle, item) in moved) set(handle, item) }
    }

    private fun withWholeNets(item: BoardItem): BoardItem = when (item) {
        is NetItem -> item.onNet(plan.now(item.net)) as BoardItem
        is Generator -> item.withNets { name ->
            plan.now(name).also { if (it != name) log.did("Reconnected ${item.name} from $name to $it.") }
        }
        else -> item
    }

    /** Which nets the pads of [board] were on, by their footprints and ids, and which nets [left] a pad for another. */
    private inner class PadMoves(board: Board) {
        private val nets = HashMap<Int, Map<Uuid, Int>>()
        val left = HashSet<Int>()

        init {
            board.items.changesSince(old.items) { handle, was, now ->
                if (was !is Footprint || now !is Footprint) return@changesSince
                val byId = was.pads.associateBy { it.id }
                val byNumber = was.pads.groupBy { it.number }
                nets[handle] = now.pads.associate { pad ->
                    val net = plan.now((byId[pad.id] ?: byNumber[pad.number]?.first() ?: pad).net)
                    if (net != pad.net) left += net
                    pad.id to net
                }
            }
        }

        /** The net that a pad was on, as that is known now. */
        fun before(footprint: Int, pad: Pad): Int = nets[footprint]?.get(pad.id) ?: pad.net
    }

    private fun tracksMoved(board: Board, pads: PadMoves): Map<Int, BoardItem> {
        val moved = HashMap<Int, BoardItem>()
        val counts = LinkedHashMap<Pair<Int, Int>, Int>()
        for (piece in piecesOn(board, pads.left)) {
            val net = netOf(board, piece.filterIsInstance<Node.PadNode>(), pads) ?: continue
            for (node in piece) {
                if (!node.followsNet || node.net == net || node.net !in pads.left) continue
                moved[node.key.handle] = (board.items[node.key.handle] as NetItem).onNet(net) as BoardItem
                counts[node.net to net] = (counts[node.net to net] ?: 0) + 1
            }
        }
        tellMoved(counts)
        return moved
    }

    /** The one net that tracks between [joined] are on, or null where they are to stay as they are. */
    private fun netOf(board: Board, joined: List<Node.PadNode>, pads: PadMoves): Int? {
        fun before(pad: Node.PadNode) = pads.before(pad.key.handle, pad.pad.pad)
        val (open, held) = joined.partition { plan.isOpen(it.net) }
        // A pad that is let go was on a net and is on none now, so what runs into it is not to be there.
        val isLetGo = open.map(::before).any { !plan.isOpen(it) && plan.isKnown(it) }
        val nets = held.mapTo(LinkedHashSet()) { it.net }
        if (nets.size > 1 || isLetGo) {
            if (joined.any { before(it) != it.net }) tellJoined(board, joined)
            return null
        }
        return nets.singleOrNull()
    }

    /** All that is joined to tracks and vias of [board] on [nets]. */
    private fun piecesOn(board: Board, nets: Set<Int>): List<List<Node>> {
        val tracks = ArrayList<Int>()
        board.items.forEach { handle, item -> if (item is NetItem && item !is Zone && item.net in nets) tracks += handle }
        return if (tracks.isEmpty()) emptyList() else before.value.after(board).pieces(tracks)
    }

    private fun tellMoved(counts: Map<Pair<Int, Int>, Int>) {
        for ((nets, count) in counts) {
            val from = log.nets.name(nets.first).ifEmpty { "no net" }
            log.did("Moved $count tracks and vias from $from to ${log.nets.name(nets.second)} with their pads.")
        }
    }

    private fun tellJoined(board: Board, pads: List<Node.PadNode>) {
        val names = pads.map {
            "${(board.items[it.key.handle] as Footprint).reference} pin ${it.pad.pad.number} (${log.nets.name(it.net)})"
        }
        log.warn("Tracks still join pins that are apart now: ${names.distinct().sorted().joinToString()}.")
    }

    /** The areas of which every pad that they reach went to one other net, on that, and the vias that only they hold. */
    private fun areasMoved(board: Board, pads: PadMoves): Map<Int, BoardItem> {
        val moved = HashMap<Int, BoardItem>()
        board.items.forEach { handle, area ->
            if (area !is Zone || !isCopperOfNet(area) || area.net !in pads.left) return@forEach
            val islands = before.value.nodesOfItem(handle).filterNot { (it as Node.Island).isThieving }
            val joined = islands.flatMap(before.value::neighbours).filter { it.net == islands[0].net }
            val nets = joined.filterIsInstance<Node.PadNode>().mapNotNullTo(LinkedHashSet()) { board.netOf(it) }.filterNot(plan::isOpen)
            if (nets.isEmpty() || area.net in nets) return@forEach
            val name = area.name.ifEmpty { "on ${area.layers.joinToString { old.layers.name(it) }}" }
            if (nets.size > 1) {
                log.warn("Area $name reaches pads of ${nets.joinToString { log.nets.name(it) }} and stays on ${log.nets.name(area.net)}.")
                return@forEach
            }
            log.did("Moved area $name from ${log.nets.name(area.net)} to ${log.nets.name(nets.single())} with its pads.")
            moved[handle] = area.copy(net = nets.single())
            for (via in joined) {
                if (via !is Node.ViaNode || !via.followsNet) continue
                if (before.value.neighbours(via).all { it.key.handle == handle }) moved[via.key.handle] = via.via.copy(net = nets.single())
            }
        }
        return moved
    }

    /** The net that a pad of the board before is on in this one, or null where it is gone. */
    private fun Board.netOf(node: Node.PadNode): Int? =
        (items.find(node.key.handle) as? Footprint)?.pads?.find { it.id == node.pad.pad.id }?.net
}
