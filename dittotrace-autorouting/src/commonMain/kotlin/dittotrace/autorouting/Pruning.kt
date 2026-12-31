package dittotrace.autorouting

import dittotrace.board.ItemKey
import dittotrace.board.TrackSegment
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.connectivity.Node
import dittotrace.board.connectivity.looseEnd
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.distanceTo
import dittotrace.geometry.nearestPoint

/**
 * This without what leads nowhere among the items under [handles]: loose tracks are cut back to where something joins them, and those
 * that join nothing go, as do vias that join nothing on another layer.
 */
internal fun Connectivity.pruned(handles: Set<Int>): Connectivity {
    var now = this
    repeat(MOST_ROUNDS) {
        val shorter = HashMap<Int, TrackSegment>()
        val gone = ArrayList<Int>()
        for (handle in handles) {
            val item = now.board.items.find(handle) ?: continue
            val end = now.looseEnd(ItemKey(handle), isPadEnough = true) ?: continue
            val cut = (item as? TrackSegment)?.let { now.cutBack(handle, it, end) }
            if (cut != null) shorter[handle] = cut else gone += handle
        }
        if (shorter.isEmpty() && gone.isEmpty()) return now
        now = now.after(
            now.board.edited {
                shorter.forEach { (handle, track) -> set(handle, track) }
                gone.forEach(::remove)
            },
        )
    }
    return now
}

/** The [track] from its other end to what joins it nearest to the loose [end], or null where nothing else joins it. */
private fun Connectivity.cutBack(handle: Int, track: TrackSegment, end: Point): TrackSegment? {
    val line = Segment(track.start, track.end)
    val reach = track.width / 2.0
    val joined = nodes(ItemKey(handle)).flatMap(::neighbours).flatMap { node ->
        when (node) {
            is Node.TrackNode -> node.joints.filter { line.nearestPoint(it).distanceTo(it) <= reach }
            is Node.PadNode -> listOf(node.pad.at)
            is Node.ViaNode -> listOf(node.via.at)
            is Node.ShapeNode -> node.joints
            is Node.Island -> emptyList()
        }
    }.map(line::nearestPoint)
    val nearest = joined.minByOrNull { it.distanceTo(end) } ?: return null
    val other = if (end == track.start) track.end else track.start
    val isShorter = nearest != end && nearest != other
    return if (isShorter) track.copy(start = other, end = nearest) else null
}

private const val MOST_ROUNDS = 100
