package dittotrace.board.editing

import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.find
import dittotrace.geometry.Arc
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.model.Uuid
import kotlin.random.Random

/**
 * The board with an arc of [radius] in each corner where two of the straight [tracks] meet and nothing else does. A corner fails where
 * a track is too short for the arc or where more meets.
 */
fun Connectivity.withRoundedTracks(tracks: Collection<Int>, radius: Int, random: Random = Random.Default): CornersChanged {
    val corners = LinkedHashMap<Set<Int>, Point>()
    val crowded = HashSet<Point>()
    val chosen = tracks.filterTo(LinkedHashSet()) { board.items.find(it) is TrackSegment }
    for (handle in chosen) {
        val track = board.items[handle] as TrackSegment
        if (track.start == track.end) continue
        for (end in listOf(track.start, track.end)) {
            val others = nodesOfItem(handle).flatMap(::neighbours).filter { end in it.joints }.map { it.key.handle }.distinct()
            if (others.none { it in chosen }) continue
            if (others.size == 1) corners[setOf(handle, others[0])] = end else crowded += end
        }
    }
    var done = 0
    val changed = board.edited {
        for ((pair, corner) in corners) {
            val (a, b) = pair.map { get(it) as TrackSegment }
            val arc = filletBetween(a, b, radius) ?: continue
            pair.zip(listOf(a.movedEnd(corner, arc.start), b.movedEnd(corner, arc.end))).forEach { (handle, shorter) ->
                if (shorter.start == shorter.end) remove(handle) else set(handle, shorter)
            }
            add(
                TrackArc(
                    Uuid.random(random), arc.start, arc.mid, arc.end, a.width, a.layer, a.net, a.hasMaskOpening, a.maskMargin, a.isLocked,
                ),
            )
            done++
        }
    }
    return CornersChanged(changed, done, corners.size - done + crowded.size)
}

private fun filletBetween(a: TrackSegment, b: TrackSegment, radius: Int): Arc? {
    val first = Segment(a.start, a.end)
    val second = Segment(b.start, b.end)
    return Arc.fillet(first, second, radius)?.takeIf { it.touches(first, second) }
}

private fun TrackSegment.movedEnd(from: Point, to: Point) = if (start == from) copy(start = to) else copy(end = to)
