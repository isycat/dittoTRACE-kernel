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
import dittotrace.board.editing.withoutAll
import dittotrace.board.onNet
import dittotrace.model.Uuid

/** The board [old] with all but its parts on the nets that these are on now. Copper goes with a net as a whole, or else with the pads it touches. */
internal class CopperUpdate(
    private val given: AnsweredBoard,
    private val plan: NetPlan,
    private val log: UpdateLog,
    private val before: Lazy<Connectivity>,
) {
    private val old = given.board

    /** What a person has to say of copper that joins what is apart now. */
    val questions = ArrayList<Question>()

    /** [board], whose parts are up to date, with the rest following them. */
    fun updated(board: Board): Board {
        val whole = board.edited {
            board.items.forEach { handle, item -> if (item !is Footprint) withWholeNets(item).let { if (it !== item) set(handle, it) } }
        }
        val pads = PadMoves(whole)
        if (pads.left.isEmpty()) return whole
        val moved = areasMoved(whole, pads) + tracksMoved(whole, pads)
        if (moved.isEmpty()) return whole
        val stay = whole.edited { for ((handle, item) in moved) item?.let { set(handle, it) } }
        return stay.withoutAll(moved.filterValues { it == null }.keys)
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

        fun before(node: Node.PadNode): Int = before(node.key.handle, node.pad.pad)

        /** Notes for the changes of those of [pads] that went to another net that copper hangs on them. */
        fun mark(pads: List<Node.PadNode>) {
            for (node in pads) if (before(node) != node.net) mark(node.key.handle, node.pad.pad.number)
        }

        fun mark(footprint: Int, number: String) =
            log.mark((old.items[footprint] as Footprint).change(ChangeId.Kind.NET, number), ChangeEffect.MOVES_COPPER)
    }

    private fun tracksMoved(board: Board, pads: PadMoves): Map<Int, BoardItem?> {
        val moved = HashMap<Int, BoardItem?>()
        val counts = LinkedHashMap<Pair<Int, Int>, Int>()
        val now = lazy { before.value.after(board) }
        for (piece in piecesOn(board, pads.left, now)) {
            val joined = piece.filterIsInstance<Node.PadNode>()
            val net = netOf(joined, pads)
            if (net == null) {
                if (joined.any { pads.before(it) != it.net }) moved += taken(board, joined, pads, now.value)
                continue
            }
            if (piece.any { it.followsNet && it.node(pads, net) }) pads.mark(joined)
            for (node in piece) {
                if (!node.followsNet || !node.node(pads, net)) continue
                moved[node.key.handle] = (board.items[node.key.handle] as NetItem).onNet(net) as BoardItem
                counts[node.net to net] = (counts[node.net to net] ?: 0) + 1
            }
        }
        tellMoved(counts)
        return moved
    }

    /** The one net that tracks between [joined] are on, or null where they are to stay as they are. */
    private fun netOf(joined: List<Node.PadNode>, pads: PadMoves): Int? {
        val (open, held) = joined.partition { plan.isOpen(it.net) }
        // A pad that is let go was on a net and is on none now, so what runs into it is not to be there.
        val isLetGo = open.map(pads::before).any { !plan.isOpen(it) && plan.isKnown(it) }
        val nets = held.mapTo(LinkedHashSet()) { it.net }
        return if (isLetGo) null else nets.singleOrNull()
    }

    /** Whether this is on a net that lost pads, and does not stay there where it follows them to [net]. */
    private fun Node.node(pads: PadMoves, net: Int) = this.net != net && this.net in pads.left

    /** What becomes of the copper between [joined] pads, of which some have left the net of the others: null for what is to go. */
    private fun taken(board: Board, joined: List<Node.PadNode>, pads: PadMoves, now: Connectivity): Map<Int, BoardItem?> {
        val gone = joined.filter { pads.before(it) != it.net }
        pads.mark(gone)
        val all = joined.map { it.ofNet(board) }.distinct()
        val removed = HashSet<Int>()
        for ((pin, ofPin) in gone.groupBy { it.ofNet(board) }) {
            val piece = ofPin.flatMap { now.branch(it) }.distinct()
            // Pads that touch each other are for the board check, as there is nothing between them to take off.
            if (piece.isEmpty()) continue
            val id = QuestionId(QuestionId.Kind.JOINED, "${pin.footprint}/${pin.pad}")
            when (given.answers[id]) {
                Answer.Remove -> {
                    log.did("Removed ${piece.size} tracks and vias to ${pin.reference} pin ${pin.pad}, which is apart from the others now.")
                    piece.mapTo(removed) { it.key.handle }
                }
                is Answer.Keep -> Unit
                else -> {
                    val net = log.nets.name(pads.before(ofPin.first()))
                    questions += Question.Joined(id, pin, net, piece.map { board.items[it.key.handle].id }.distinct(), all)
                }
            }
        }
        if (removed.isEmpty()) tellJoined(all)
        return removed.associateWith { null }
    }

    private fun Node.PadNode.ofNet(board: Board): PadOfNet =
        (board.items[key.handle] as Footprint).let { PadOfNet(it.id, it.reference, pad.pad.number, log.nets.name(net)) }

    /** The tracks and vias from [pad] on, as far as they go on in one way only, or else those that touch it. */
    private fun Connectivity.branch(pad: Node.PadNode): List<Node> = lonelyBranch(pad).ifEmpty { neighbours(pad).filter { it.followsNet } }

    private fun Connectivity.lonelyBranch(pad: Node.PadNode): List<Node> {
        val branch = ArrayList<Node>()
        for (start in neighbours(pad)) {
            val seen = hashSetOf<Node>(pad)
            var node: Node? = start
            while (node != null && node.followsNet) {
                seen += node
                val next = neighbours(node).filter { it !is Node.Island && it !in seen }
                // What goes on to things that do not touch each other runs through here, and is not only for this pad.
                if (next.any { a -> next.any { b -> a != b && b !in neighbours(a) } }) break
                branch += node
                node = next.singleOrNull()
            }
        }
        return branch
    }

    /** All that is joined to tracks and vias of [board] on [nets]. */
    private fun piecesOn(board: Board, nets: Set<Int>, now: Lazy<Connectivity>): List<List<Node>> {
        val tracks = ArrayList<Int>()
        board.items.forEach { handle, item -> if (item is NetItem && item !is Zone && item.net in nets) tracks += handle }
        return if (tracks.isEmpty()) emptyList() else now.value.pieces(tracks)
    }

    private fun tellMoved(counts: Map<Pair<Int, Int>, Int>) {
        for ((nets, count) in counts) {
            val from = log.nets.name(nets.first).ifEmpty { "no net" }
            log.did("Moved $count tracks and vias from $from to ${log.nets.name(nets.second)} with their pads.")
        }
    }

    private fun tellJoined(pads: List<PadOfNet>) {
        val names = pads.map { "${it.reference} pin ${it.pad} (${it.net})" }
        log.warn("Tracks still join pins that are apart now: ${names.distinct().sorted().joinToString()}.")
    }

    /**
     * The areas of which every pad that they reach went to one other net, on that, and the vias that only they hold. Null stands for one
     * that is to go.
     */
    private fun areasMoved(board: Board, pads: PadMoves): Map<Int, BoardItem?> {
        val moved = HashMap<Int, BoardItem?>()
        board.items.forEach { handle, area ->
            if (area is Zone && isCopperOfNet(area) && area.net in pads.left) moved += areaMoved(board, handle, area, pads)
        }
        return moved
    }

    private fun areaMoved(board: Board, handle: Int, area: Zone, pads: PadMoves): Map<Int, BoardItem?> {
        val islands = before.value.nodesOfItem(handle).filterNot { (it as Node.Island).isThieving }
        val joined = islands.flatMap(before.value::neighbours).filter { it.net == islands[0].net }
        val reached = joined.filterIsInstance<Node.PadNode>()
        val nets = reached.mapNotNullTo(LinkedHashSet()) { board.netOf(it) }.filterNot(plan::isOpen)
        if (nets.isEmpty() || area.net in nets) return emptyMap()
        for (pad in reached) pads.mark(pad.key.handle, pad.pad.pad.number)
        val name = nameOf(area)
        val answer = given.answers[QuestionId(QuestionId.Kind.AREA, area.id.toString())]
        val net = nets.singleOrNull() ?: (answer as? Answer.IsNet)?.let { plan.netCalled(it.net) }?.takeIf { it in nets }
        if (net == null) {
            val padsOfNets = reached.mapNotNull { pad ->
                board.netOf(pad)?.takeIf { it in nets }?.let { pad.ofNet(board).copy(net = log.nets.name(it)) }
            }
            return leftArea(handle, area, nets, padsOfNets.distinct(), answer)
        }
        log.did("Moved area $name from ${log.nets.name(area.net)} to ${log.nets.name(net)} with its pads.")
        val vias = joined.filterIsInstance<Node.ViaNode>().filter { via ->
            via.followsNet && before.value.neighbours(via).all { it.key.handle == handle }
        }
        return vias.associate { it.key.handle to it.via.copy(net = net) } + (handle to area.copy(net = net))
    }

    private fun nameOf(area: Zone): String = area.name.ifEmpty { "on ${area.layers.joinToString { old.layers.name(it) }}" }

    /** What becomes of an [area] that reaches pads on several [nets], where the [answer] is none of these. */
    private fun leftArea(handle: Int, area: Zone, nets: List<Int>, pads: List<PadOfNet>, answer: Answer?): Map<Int, BoardItem?> {
        val name = nameOf(area)
        if (answer == Answer.Remove) {
            log.did("Removed area $name.")
            return mapOf(handle to null)
        }
        if (answer !is Answer.Keep) {
            questions += Question.AreaOnSeveral(area.id, log.nets.name(area.net), nets.map(log.nets::name).sorted(), pads)
        }
        log.warn("Area $name reaches pads of ${nets.joinToString { log.nets.name(it) }} and stays on ${log.nets.name(area.net)}.")
        return emptyMap()
    }

    /** The net that a pad of the board before is on in this one, or null where it is gone. */
    private fun Board.netOf(node: Node.PadNode): Int? =
        (items.find(node.key.handle) as? Footprint)?.pads?.find { it.id == node.pad.pad.id }?.net
}
