package dittotrace.board.channels

import dittotrace.board.RuleArea.PlacementSource.OfGroup
import dittotrace.geometry.PointList
import dittotrace.geometry.Polyline
import dittotrace.geometry.convexHull
import dittotrace.geometry.corners
import dittotrace.geometry.orthogonalHull

private const val AREA_MARGIN = 100_000

/** The outline of an area for [items]. */
internal fun ChannelBoard.outlineOf(items: Collection<Int>): Polyline = orthogonalHull(boxes(items, AREA_MARGIN), AREA_MARGIN)

/** Finds the outline of the area for what [source] says. The areas [old] that it takes the place of do not count. */
internal class AreaOutline(private val on: ChannelBoard, private val source: ChannelSource, private val old: Set<Int>) {
    private val parts = source.parts

    /** Null where there is nothing in the area. */
    fun outline(): Polyline? {
        val items = if (source.source is OfGroup) {
            on.groupsNamed(source.source.name).flatMapTo(LinkedHashSet(), on::contents)
        } else {
            around()
        }
        items -= old
        return on.outlineOf(items).takeIf { it.size > 0 }
    }

    /** The footprints with what is in groups with them, and the tracks between them. */
    private fun around(): MutableSet<Int> {
        val items = LinkedHashSet(parts)
        parts.flatMapTo(LinkedHashSet()) { on.groupsAround(it) }.forEach { items += on.contents(it) }
        val tracks = on.nets(parts).associateWith { on.conductors[it].orEmpty() }
        for ((net, own) in tracks) if (on.owners.getValue(net).all(parts::contains)) items += own
        val corners = PointList()
        on.boxes(items - old, AREA_MARGIN).forEach { box -> box.corners().forEach(corners::add) }
        val hull = Polyline(convexHull(corners), closed = true)
        for (track in tracks.values.flatten()) {
            if (track in items || on.holder(track) != null) continue
            val box = on.box(track)?.inflated(AREA_MARGIN) ?: continue
            if (box.corners().all { hull.contains(it, HULL_ACCURACY) }) items += track
        }
        return items
    }

    private companion object {
        const val HULL_ACCURACY = 2
    }
}
