package dittotrace.board.handles

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.isOnEdge
import dittotrace.handles.Handle
import dittotrace.handles.HandleId

/** The handle [id] of the item [item] of a board. */
data class PickedHandle(val item: Int, val id: HandleId) : Comparable<PickedHandle> {
    override fun compareTo(other: PickedHandle): Int = compareValuesBy(this, other, { it.item }, { it.id })
}

/** The handles of this item that can be moved together with those of others. */
fun BoardItem.pickableHandles(isPart: Boolean = false, isInEditor: Boolean = false): List<Handle> =
    if (dragKind(isPart, isInEditor) == DragKind.RESHAPED) handles()?.all.orEmpty().filter { it.isPickable } else emptyList()

/** The chosen handles after a click on [handle]: that alone, or with [adds] the others with it, or without it if it was chosen. */
fun Set<PickedHandle>.afterClick(handle: PickedHandle, adds: Boolean): Set<PickedHandle> = when {
    !adds -> setOf(handle)
    handle in this -> this - handle
    else -> this + handle
}

/** The points of the items [items] that can be picked and are in [area] or on its edge. Sides are not picked by their middles. */
fun Board.handlesIn(area: Polyline, items: Collection<Int>, isInEditor: Boolean = false): Set<PickedHandle> {
    if (area.size < LEAST_AREA) return emptySet()
    fun isInside(p: Point) = p in area.box && (area.contains(p) || area.isOnEdge(p, 0))
    return items.flatMapTo(LinkedHashSet()) { item ->
        this.items[item].pickableHandles(isInEditor = isInEditor).filter {
            !it.id.isSide && isInside(it.at)
        }.map { PickedHandle(item, it.id) }
    }
}

private const val LEAST_AREA = 3
