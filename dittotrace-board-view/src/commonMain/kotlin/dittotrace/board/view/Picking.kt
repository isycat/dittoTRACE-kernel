package dittotrace.board.view

import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Dimension
import dittotrace.board.ItemKey
import dittotrace.board.ReferencePoint
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.topToBottom

/** The kinds of things that a click can pick or leave alone. */
enum class Pickable {
    FOOTPRINTS,
    PADS,
    TRACKS,
    VIAS,
    ZONES,
    RULE_AREAS,
    TEXTS,
    DRAWINGS,
    DIMENSIONS,
    POINTS,
    ;

    companion object {
        fun of(item: PlacedItem): Pickable = when (item) {
            is FootprintItem -> FOOTPRINTS
            is PadItem -> PADS
            is TrackItem -> TRACKS
            is ViaItem -> VIAS
            is ZoneItem -> if (item.item.rule == null) ZONES else RULE_AREAS
            is DrawnItem -> when (item.item) {
                is BoardText, is BoardTextBox -> TEXTS
                is Dimension -> DIMENSIONS
                is ReferencePoint -> POINTS
                else -> if (item.key.part == ItemKey.Part.FIELD) TEXTS else DRAWINGS
            }
        }
    }
}

/** What a click or a frame may pick. */
data class PickFilter(
    val kinds: Set<Pickable> = Pickable.entries.toSet(),
    /** Whether what is locked can be picked, by itself or as a part of a footprint that is. */
    val picksLocked: Boolean = true,
    /** The layers that are shown. What is on none of them is not there for a click. */
    val layers: LayerSet = LayerSet.ALL,
) {
    fun allows(item: PlacedItem): Boolean = Pickable.of(item) in kinds &&
        (picksLocked || !(item.item.isLocked || item.footprint?.isLocked == true)) && item.layers.intersects(layers)

    /** This with a click picking things of [kind], or not any more. */
    fun with(kind: Pickable, isPicked: Boolean): PickFilter = copy(kinds = if (isPicked) kinds + kind else kinds - kind)
}

/**
 * What a click at [p] can pick, what it most likely means first: what is on [front], the layer that is worked on, then what lies beneath
 * layer by layer as seen from the front or [isFromBack], and on each layer the smallest first and footprints as wholes last. A click on what is picked already can so go
 * on to the next.
 */
fun BoardView.pick(p: Point, reach: Int, front: Layer, filter: PickFilter = PickFilter(), isFromBack: Boolean = false): List<PlacedItem> {
    val order = filter.layers.topToBottom().let { if (isFromBack) it.asReversed() else it }
    val depths = IntArray(Layer.COUNT) { Int.MAX_VALUE }
    order.forEachIndexed { i, layer -> depths[layer.id] = i }
    if (front.isOnBoard) depths[front.id] = -1
    fun depth(item: PlacedItem): Int = (item.layers and filter.layers).minOf { depths[it.id] }
    val byDepth = compareBy(::depth).thenBy { it is FootprintItem }
    // What is right under the pointer goes before what is only near it.
    val exact = at(p, 0, filter.layers).filter(filter::allows).sortedWith(byDepth)
    val keys = exact.mapTo(HashSet()) { it.key }
    return exact + at(p, reach, filter.layers).filter { it.key !in keys && filter.allows(it) }.sortedWith(byDepth)
}

/** What a frame around [area] picks of what [filter] allows. */
fun BoardView.pick(area: Box, whole: Boolean, filter: PickFilter): List<PlacedItem> =
    inside(area, whole, filter.layers).filter(filter::allows)
