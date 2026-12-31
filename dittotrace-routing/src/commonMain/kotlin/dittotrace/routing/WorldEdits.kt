package dittotrace.routing

import dittotrace.geometry.BoxTree
import dittotrace.geometry.Point
import dittotrace.geometry.Shape

/** Puts [piece] in unless one just like it is there. Whether it was put in. */
fun World.addUnlessThere(piece: LinkedItem): Boolean {
    if (piece is RoutedSegment && (piece.segment.a == piece.segment.b || twin(piece) != null)) return false
    if (piece is RoutedArc && twin(piece) != null) return false
    add(piece)
    return true
}

/** Puts many things in at once, which is faster than one by one. Only for a root that is empty. */
fun World.addAll(items: List<RoutedItem>) {
    check(isRoot && own.isEmpty())
    val slots = ArrayList<MutableList<Int>>()
    for (item in items) {
        register(item)
        val index = treeOf(item)
        while (slots.size <= index) slots += ArrayList<Int>()
        slots[index] += item.slot
        linkAll(item)
    }
    trees = Array(maxOf(1, slots.size)) { index ->
        val here = slots.getOrNull(index).orEmpty()
        BoxTree.of(here.map { boxOf(own[it]!!) }, here.toIntArray())
    }
}

fun World.removeMarked(marks: Int) {
    for (item in own.toList()) if (item != null && item.marks and marks != 0) remove(item)
}

/** Forgets ranks, and those of [marks], of all that was put into this branch. */
fun World.clearRanks(marks: Int = Marks.HEAD or Marks.VIOLATION) {
    for (item in own) {
        item?.rank = -1
        item?.mark(item.marks and marks.inv())
    }
}

fun World.lockJoint(at: Point, item: RoutedItem, isLocked: Boolean) = change(at, item.net, item.layers) { it.locked(isLocked) }

fun World.replace(old: RoutedItem, new: RoutedItem) {
    remove(old)
    add(new)
}

fun World.replace(old: Line, new: Line, allowsTwins: Boolean = false) {
    remove(old)
    add(new, allowsTwins)
}

fun World.addEdgeOpening(shape: Shape) {
    root.edgeOpenings += shape
}

/** Takes over what [branch] changed. The branch and all others are of no use then. */
fun World.commit(branch: World) {
    if (branch.isRoot) return
    for (item in branch.gone) remove(item)
    for (item in branch.own) {
        if (item == null) continue
        item.rank = -1
        item.unmark()
        add(item)
    }
}
