package dittotrace.routing

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Drill
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.Nets
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.board.Track
import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.UnusedRings
import dittotrace.board.Via
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Table
import dittotrace.model.Uuid
import kotlin.random.Random

/** Puts what changed in [world], a branch, on [board]. New items get ids from [random], and are in the groups of what they replace. */
internal class RouteCommit(
    private val board: Board,
    private val world: World,
    private val numbers: BoardLayerNumbers,
    private val random: Random,
) {
    fun board(): Board {
        val removed = world.removed.filter { it.parent != null && !it.isVirtual }
        val added = world.added.filterTo(ArrayList()) { !it.isVirtual }
        val changes = LinkedHashMap<Int, BoardItem?>()
        for (old in removed) {
            val parent = checkNotNull(old.parent)
            val new = added.firstOrNull { it.parent === parent }
            added.remove(new)
            changes[parent.key.handle] = new?.let { item(it, parent.item.id) }
        }
        val gone = removed.mapNotNullTo(HashSet()) { it.parent }
        val successors = HashMap<Uuid, MutableList<Uuid>>()
        val news = added.mapNotNull { piece ->
            item(piece, Uuid.random(random))?.also { new ->
                val source = piece.source
                if (source != null && source in gone) successors.getOrPut(source.item.id, ::ArrayList) += new.id
            }
        }
        return board.edited {
            for ((handle, item) in changes) if (item == null) remove(handle) else set(handle, item)
            for (item in news) add(item)
            val lost = gone.filter { changes[it.key.handle] == null }.mapTo(HashSet()) { it.item.id }
            if (lost.isNotEmpty()) regroup(lost, successors)
        }
    }

    private fun Table.Editor<BoardItem>.regroup(lost: Set<Uuid>, successors: Map<Uuid, List<Uuid>>) {
        board.items.forEach { handle, item ->
            fun renewed(members: List<Uuid>) = members.filter { it !in lost } + members.flatMap { successors[it].orEmpty() }
            when (item) {
                is Group -> if (item.members.any { it in lost }) set(handle, item.copy(members = renewed(item.members)))
                is Generator -> if (item.members.any { it in lost }) set(handle, item.copy(members = renewed(item.members)))
                else -> Unit
            }
        }
    }

    private fun item(piece: RoutedItem, id: Uuid): BoardItem? {
        val net = if (piece.net > 0) piece.net else Nets.NONE
        val source = piece.source?.item
        val layer = numbers.layer(piece.layers.start)
        return when (piece) {
            is RoutedSegment -> {
                val track = source as? Track
                TrackSegment(
                    id, piece.segment.a, piece.segment.b, piece.width, layer, net, track?.hasMaskOpening ?: false, track?.maskMargin,
                    piece.isLocked, track?.properties.orEmpty(),
                )
            }
            is RoutedArc -> {
                val track = source as? Track
                TrackArc(
                    id, piece.arc.start, piece.arc.mid, piece.arc.end, piece.width, layer, net, track?.hasMaskOpening ?: false,
                    track?.maskMargin, piece.isLocked, track?.properties.orEmpty(),
                )
            }
            is RoutedVia -> via(piece, source as? Via, id, net)
            else -> null
        }
    }

    /** A via like the one that [via] came from, or a plain one. */
    private fun via(via: RoutedVia, source: Via?, id: Uuid, net: Int): Via {
        val first = numbers.layer(via.layers.start)
        val last = numbers.layer(via.layers.end)
        val isSame = source != null && source.drill == via.drill && source.first == first && source.last == last &&
            source.width(first) == via.diameter(via.layers.start)
        if (source != null && isSame) {
            return source.copy(
                id = id,
                at = via.at,
                net = net,
                isFree = via.form.isFree,
                isLocked = via.isLocked,
            )
        }
        val size = via.form.diameters.first()
        val stack = PadStack(
            mapOf(Layer.FRONT_COPPER to PadShape(size = Point(size, size))),
            drill = Drill(Point(via.drill, via.drill), first = first, last = last),
            unusedRings = if (via.form.joinsEndsOnly) UnusedRings.ONLY_ENDS else UnusedRings.KEEP,
        )
        return Via(id, via.at, stack, via.form.kind, first, last, net, via.form.isFree, isLocked = via.isLocked)
    }
}
