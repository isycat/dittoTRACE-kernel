package dittotrace.routing

import dittotrace.geometry.Box
import dittotrace.geometry.Corner
import dittotrace.geometry.Direction
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.contains
import dittotrace.geometry.nextShape
import dittotrace.geometry.simplify
import dittotrace.geometry.slice

fun Line.cornerCount(corners: Set<Corner>): Int = (0 until path.segmentCount - 1).count { i ->
    val before = Direction.of(path.segment(i))
    val after = Direction.of(path.segment(i + 1))
    before != null && after != null && before.cornerWith(after) in corners
}

/** Keeps the corners from [first] to [last] and the links to the pieces between. */
fun Line.clip(first: Int, last: Int) {
    var firstLink = 0
    var lastLink = maxOf(0, pieces.size - 1)
    var link = 0
    var i = 0
    while (i >= 0 && i < path.size) {
        if (i <= first) firstLink = link
        if (i >= last - 1 || link >= lastLink) {
            lastLink = link
            break
        }
        i = path.nextShape(i)
        link++
    }
    path = path.slice(first, last)
    if (isLinked) pieces = ArrayList(pieces.subList(firstLink, minOf(lastLink + 1, pieces.size)))
}

/** The box around all that is not the same in [other], or null where nothing is. */
fun Line.changedArea(other: Line): Box? {
    val mine = path.copy().also { it.simplify() }
    val its = other.path.copy().also { it.simplify() }
    val shared = minOf(mine.size, its.size)
    var first = shared
    for (i in 0 until shared) {
        if (mine[i] == its[i]) continue
        if (i == shared - 1 || !mine.segment(i).contains(its[i])) {
            first = i
            break
        }
    }
    val same = (0 until shared).firstOrNull { mine[mine.size - 1 - it] != its[its.size - 1 - it] }
    var area = Box.EMPTY
    for (i in first until (if (same == null) mine.size else mine.size - same)) area = area.merged(mine[i])
    for (i in first until (if (same == null) its.size else its.size - same)) area = area.merged(its[i])
    return if (area.isEmpty) null else area.inflated(maxOf(width, other.width))
}

fun Line.indexOf(segment: Segment): Int = (0 until path.segmentCount).firstOrNull { path.segment(it) == segment } ?: -1

fun Line.pieceAlong(segment: Segment): RoutedSegment? = pieces.firstNotNullOfOrNull {
    if (it is RoutedSegment && it.segment.isSameAs(segment)) it else null
}

fun Line.pieceThrough(p: Point): RoutedSegment? = pieces.firstNotNullOfOrNull {
    if (it is RoutedSegment &&
        it.segment.contains(p)
    ) {
        it
    } else {
        null
    }
}

/** A line on another path with the net, width and layers of this one, and nothing else. */
fun Line.like(path: Polyline): Line = Line(path, width, layers, net, source).also {
    it.snapDistance = snapDistance
    it.ownRank = ownRank
    it.ownMarks = ownMarks
}

fun Line.removeVia() {
    via?.let(::unlink)
    via = null
}

/** Gives the via at the end another diameter and drill. */
fun Line.resizeVia(diameter: Int, drill: Int) {
    val old = via ?: return
    via = old.with(form = old.form.copy(mode = ViaForm.Mode.SAME, diameters = listOf(diameter), drill = drill))
}

/** Whether both have the same ends, whichever way they go. */
internal fun Segment.isSameAs(other: Segment): Boolean = this == other || (a == other.b && b == other.a)
