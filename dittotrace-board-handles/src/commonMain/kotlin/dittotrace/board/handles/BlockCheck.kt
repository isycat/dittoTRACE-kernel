package dittotrace.board.handles

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.Zone
import dittotrace.board.view.BoardOutline
import dittotrace.geometry.Polygon
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.crossesItself
import dittotrace.geometry.first
import dittotrace.geometry.hasTouchingHoles
import dittotrace.model.Layer

/** What was in order about the items [handles] of the board [before] and has to be so after they were moved. */
class BlockCheck(before: Board, handles: Collection<Int>, private val isInEditor: Boolean = false) {
    private val zones = handles.filter { (before.items[it] as? Zone)?.outline?.isSound() == true }
    private val hadOutline = !isInEditor && handles.any { before.isOnEdge(it) } && BoardOutline.of(before).isWhole

    /** What is broken on [after], null where nothing is. */
    fun fault(after: Board): BlockRefusal? = when {
        zones.any { (after.items[it] as? Zone)?.outline?.isSound() == false } -> BlockRefusal.BREAKS_ZONE
        hadOutline && !BoardOutline.of(after).isWhole -> BlockRefusal.BREAKS_OUTLINE
        else -> null
    }

    private fun Board.isOnEdge(handle: Int): Boolean = when (val item = items[handle]) {
        is BoardShape -> item.layer == Layer.EDGE_CUTS
        is Footprint -> item.drawings.any { it is BoardShape && it.layer == Layer.EDGE_CUTS }
        else -> false
    }
}

/** Whether the holes are apart from each other and in the outline, and nothing crosses itself. */
private fun Polygon.isSound(): Boolean {
    if (contours.any { it.size < LEAST_CORNERS } || holes.any { !outline.contains(it.first()) }) return false
    val area = PolygonSet(mutableListOf(this))
    return !area.hasTouchingHoles() && !area.crossesItself(0)
}

private const val LEAST_CORNERS = 3
