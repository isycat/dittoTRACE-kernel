package dittotrace.autorouting

import dittotrace.board.ItemKey
import dittotrace.board.Track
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
    var suspects: Collection<Int> = handles
    repeat(MOST_ROUNDS) {
        val shorter = HashMap<Int, TrackSegment>()
        val gone = ArrayList<Int>()
        for (handle in suspects) {
            val item = now.board.items.find(handle) ?: continue
            val end = now.looseEnd(ItemKey(handle), isPadEnough = true) ?: continue
            val cut = (item as? TrackSegment)?.let { now.cutBack(handle, it, end) }
            if (cut != null) shorter[handle] = cut else gone += handle
        }
        if (shorter.isEmpty() && gone.isEmpty()) return now
        // Only what was joined to something that is not there any more can be loose now.
        val near = (shorter.keys + gone).flatMapTo(LinkedHashSet(shorter.keys)) { now.joinedTo(it) }
        suspects = near.filter { it in handles } - gone.toSet()
        now = now.after(
            now.board.edited {
                shorter.forEach { (handle, track) -> set(handle, track) }
                gone.forEach(::remove)
            },
        )
    }
    return now
}

/** The handles of what is joined to the item under [handle]. */
private fun Connectivity.joinedTo(handle: Int): List<Int> = nodes(ItemKey(handle)).flatMap(::neighbours).map { it.key.handle }

/** The [track] from its other end to what joins it nearest to the loose [end], or null where nothing else joins it. */
private fun Connectivity.cutBack(handle: Int, track: TrackSegment, end: Point): TrackSegment? {
    val line = Segment(track.start, track.end)
    val joined = nodes(ItemKey(handle)).flatMap(::neighbours).flatMap { node ->
        when (node) {
            is Node.TrackNode -> node.track.placesOn(line, track.width)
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

/** Where this joins a track along [line] that is so [wide]: at its ends, or where both cross. */
private fun Track.placesOn(line: Segment, wide: Int): List<Point> {
    // Tracks are joined as soon as their copper meets, so an end can be a little beside the line.
    val reach = (width + wide) / 2.0
    val crossing = (this as? TrackSegment)?.let { line.nearestPoint(Segment(it.start, it.end)) }
    return listOf(start, end).filter { line.nearestPoint(it).distanceTo(it) <= reach } + listOfNotNull(crossing)
}

private const val MOST_ROUNDS = 100
