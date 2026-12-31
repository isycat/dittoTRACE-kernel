package dittotrace.board.zones.teardrops

import dittotrace.board.ItemKey
import dittotrace.board.TeardropStyle
import dittotrace.board.Zone
import dittotrace.board.rules.BoardFacts
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import kotlin.math.max
import kotlin.math.min

/** One end of a track: that at [Track.start][dittotrace.board.Track.start], or the other. */
internal data class TrackEnd(val track: ItemKey, val isStart: Boolean)

/** How far from the middle of something as wide as [width] a teardrop in this style can be, at most. */
private fun TeardropStyle.reach(width: Int): Int {
    val length = (width * lengthRatio).rounded()
    return width + if (longest > 0) min(longest, length) else length
}

private val PlacedItem.teardrops: TeardropStyle? get() = when (this) {
    is PadItem -> item.teardrops
    is ViaItem -> item.teardrops
    else -> null
}

private fun PlacedItem.teardropReach(): Int = teardrops?.takeIf { it.isOn }?.reach(max(box.width, box.height).toInt()) ?: 0

private fun Box.around(p: Point, distance: Int) = Box(p.x, p.y, p.x, p.y).inflated(distance).intersects(this)

/**
 * The pads, vias and track ends of a board whose teardrops are out of date since something near them changed. [clearance] is the
 * widest there is, and [trackStyle] that of teardrops between tracks.
 */
internal class StaleTeardrops(private val facts: BoardFacts, private val clearance: Int, private val trackStyle: TeardropStyle) {
    private val view = facts.view
    private val holeSet = LinkedHashSet<PlacedItem>()
    private val endSet = LinkedHashSet<TrackEnd>()
    private val touched = LinkedHashSet<ZoneItem>()
    private val reach: Int

    init {
        var widest = 0
        view.forEach {
            widest = max(
                widest,
                if (it is TrackItem) (if (trackStyle.isOn) trackStyle.reach(it.item.width) else 0) else it.teardropReach(),
            )
        }
        reach = widest
    }

    /** The pads and vias. */
    val holes: Set<PlacedItem> get() = holeSet
    val ends: Set<TrackEnd> get() = endSet

    /** Adds what differs from the board as it was [before], but for its zones. */
    fun addChanges(before: BoardFacts) {
        facts.board.items.changesSince(before.board.items) { handle, was, now ->
            val old = was?.takeIf { it !is Zone }?.let { before.view[ItemKey(handle)] }
            val new = now?.takeIf { it !is Zone }?.let { view[ItemKey(handle)] }
            for (item in listOfNotNull(old, new)) {
                if (item is FootprintItem) item.parts.forEach { if (it !is ZoneItem) add(it) } else add(item)
            }
        }
    }

    private fun add(item: PlacedItem) {
        for (layer in item.layers and LayerSet.ALL_COPPER) add(layer, item.box)
    }

    /** Adds what a change in [box] can touch. Returns whether that is more than before. */
    fun add(layer: Layer, box: Box): Boolean {
        val count = holeSet.size + endSet.size
        val near = box.inflated(clearance)
        view.forEach(layer, near.inflated(reach)) { item ->
            when (item) {
                is PadItem, is ViaItem -> item.teardropReach().let { if (it > 0 && item.box.inflated(it).intersects(near)) holeSet += item }
                is TrackItem -> if (trackStyle.isOn) {
                    val distance = trackStyle.reach(item.item.width)
                    if (near.around(item.item.start, distance)) endSet += TrackEnd(item.key, isStart = true)
                    if (near.around(item.item.end, distance)) endSet += TrackEnd(item.key, isStart = false)
                }
                is ZoneItem -> if (item.isTeardrop && item.parent == null && item.box.intersects(near)) touched += item
                else -> Unit
            }
        }
        return holeSet.size + endSet.size > count
    }

    /** The teardrops there are at these places, with those in the mask. */
    fun zones(): Set<ZoneItem> {
        val copper = LinkedHashSet(touched)
        val connectivity = facts.connectivity.value
        for (hole in holeSet) {
            for (key in connectivity.joinedTo(hole.key)) {
                (view[key] as? ZoneItem)?.let { if (it.item.teardrop == Zone.Teardrop.AT_PAD && it.parent == null) copper += it }
            }
        }
        for (end in endSet) {
            val track = view[end.track] as TrackItem
            val p = if (end.isStart) track.item.start else track.item.end
            view.forEach(track.item.layer, Box(p.x, p.y, p.x, p.y)) { zone ->
                if (zone is ZoneItem && zone.item.teardrop == Zone.Teardrop.AT_TRACK_END && zone.parent == null &&
                    zone.net == track.net
                ) {
                    copper += zone
                }
            }
        }
        val all = LinkedHashSet(copper)
        for (zone in copper) {
            val (side, maskSide) = when (zone.item.layers.first()) {
                Layer.FRONT_COPPER -> Layer.FRONT_COPPER to Layer.FRONT_MASK
                Layer.BACK_COPPER -> Layer.BACK_COPPER to Layer.BACK_MASK
                else -> continue
            }
            view.forEach(maskSide, zone.box) { mask ->
                if (mask is ZoneItem && mask.isTeardrop && mask !in all && isUnder(mask, zone)) {
                    var isKept = false
                    view.forEach(side, mask.box) {
                        if (it is ZoneItem && it.isTeardrop && it !in copper &&
                            isUnder(mask, it)
                        ) {
                            isKept = true
                        }
                    }
                    if (!isKept || mask.item.id == zone.item.id.next()) all += mask
                }
            }
        }
        return all
    }

    private fun isUnder(mask: ZoneItem, copper: ZoneItem): Boolean =
        mask.item.id == copper.item.id.next() || (copper.box.center in mask.box && mask.box.center in copper.box)
}
