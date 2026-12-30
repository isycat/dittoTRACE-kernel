package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.NetItem
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.connectivity.Node

/** Finds which of the footprints that took the place of others no longer suit the copper around them. */
internal class ExchangeFit(private val old: Board, private val new: Board, private val before: Lazy<Connectivity>) {
    private val after by lazy { before.value.after(new) }

    /** What a person has to say to the exchange at [handle], or null where nothing comes apart by it. */
    fun question(handle: Int): Question.OtherFootprint? {
        val was = old.items[handle] as Footprint
        val now = new.items.find(handle) as? Footprint ?: return null
        val (then, next) = Around(old, before.value, handle) to Around(new, after, handle)
        val missing = then.copper.filter { then.touches(it, isOwn = true) }.count {
            new.items.find(it) != null &&
                !next.touches(it, isOwn = true)
        }
        val touching = next.copper.filter { next.touches(it, isOwn = false) }.count { !then.touches(it, isOwn = false) }
        if (missing + touching == 0) return null
        return Question.OtherFootprint(
            was.change(ChangeId.Kind.FOOTPRINT),
            was.reference,
            was.source.name,
            now.source.name,
            missing,
            touching,
        )
    }

    /** What touches the footprint at [handle] of [board]. The nets are those of the board, as [connectivity] has tracks follow pads. */
    private class Around(private val board: Board, private val connectivity: Connectivity, private val handle: Int) {
        /** The tracks and vias that touch its pads. */
        val copper: List<Int> = connectivity.nodesOfItem(handle).flatMap(connectivity::neighbours)
            .filter { it is Node.TrackNode || it is Node.ViaNode }.map { it.key.handle }.distinct()

        /** Whether the track or via at [copper] touches a pad of its own net, or else one of another. */
        fun touches(copper: Int, isOwn: Boolean): Boolean {
            val net = (board.items.find(copper) as? NetItem)?.net ?: return false
            val pads = connectivity.nodesOfItem(copper).flatMap(connectivity::neighbours)
                .filter { it is Node.PadNode && it.key.handle == handle }
            return pads.any { (it.net == net) == isOwn }
        }
    }
}
