package dittotrace.schematic.editing

import dittotrace.drawing.LineStyle
import dittotrace.drawing.Stroke
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.isPointOnSegment
import dittotrace.schematic.Junction
import dittotrace.schematic.Line
import dittotrace.schematic.NoConnect
import dittotrace.schematic.connectionPoints
import dittotrace.schematic.isWired

internal fun Point.box(): Box = Box(x, y, x, y)

internal val Line.box: Box get() = Box.ofCorners(start, end)

internal fun Line.hasEnd(p: Point): Boolean = start == p || end == p

internal operator fun Line.contains(p: Point): Boolean = isPointOnSegment(start, end, p)

private fun looksLike(first: Stroke, second: Stroke): Boolean {
    fun Stroke.drawn() = if (style == LineStyle.DEFAULT) copy(style = LineStyle.SOLID) else this
    return first.drawn() == second.drawn()
}

private fun Line.isAlong(other: Line): Boolean {
    val direction = end - start
    return direction.cross(other.end - other.start) == 0L && direction.cross(other.start - start) == 0L
}

/** This line made as long as both, null where they are not in line, not of one kind or not in touch. */
internal fun Line.joined(other: Line): Line? {
    if (kind != other.kind || stroke != other.stroke || !isAlong(other)) return null
    val (from, to) = minOf(start, end) to maxOf(start, end)
    val (otherFrom, otherTo) = minOf(other.start, other.end) to maxOf(other.start, other.end)
    if (to < otherFrom || otherTo < from) return null
    return copy(start = minOf(from, otherFrom), end = maxOf(to, otherTo))
}

/** The one point where two lines in line meet end to end, null where they overlap. */
private fun Line.touchPoint(other: Line): Point? = when {
    maxOf(start, end) == minOf(other.start, other.end) -> maxOf(start, end)
    minOf(start, end) == maxOf(other.start, other.end) -> minOf(start, end)
    else -> null
}

/**
 * Tidies the sheet wherever it was changed: takes away lines without length, second ones at one place and dots that say
 * nothing, and makes one line of those that go on in each other. Dots and lines in [kept] are not taken away.
 */
fun SheetDraft.tidy(kept: Set<Int> = emptySet()) {
    val changed = takeChanged().flatMapTo(LinkedHashSet()) { near(it) }
    val lines = changed.filter { (find(it) as? Line)?.isWired == true }
    val points = changed.filter { handle -> find(handle).let { it is Junction || it is NoConnect } }
    for (handle in points.sorted()) {
        val at = (find(handle) as? Junction)?.at ?: continue
        if (handle !in kept && !jointAt(at, breakWhereCrossed = true).takesDot) remove(handle)
    }
    for (handle in points.sorted()) removeSame(handle)
    val waiting = ArrayDeque(lines.sortedBy { (get(it) as Line).box.left })
    while (waiting.isNotEmpty()) {
        val handle = waiting.removeFirst()
        val line = find(handle) as? Line ?: continue
        if (line.start == line.end) {
            remove(handle)
        } else if (joinOther(handle, line)) {
            waiting.addFirst(handle)
        }
    }
    takeChanged()
}

/** Takes away the dots or crosses where that of [handle] is. */
private fun SheetDraft.removeSame(handle: Int) {
    val item = find(handle) ?: return
    val at = file.connectionPoints(item).single()
    for (other in near(at)) if (other > handle && get(other)::class == item::class) remove(other)
}

/** Joins the [line] of [handle] with one it goes on in or lies on, if there is one. */
private fun SheetDraft.joinOther(handle: Int, line: Line): Boolean {
    for (other in linesNear(line.box)) {
        val joined = (if (other == handle) null else joined(line, get(other) as Line)) ?: continue
        remove(other)
        if (joined != line) set(handle, joined)
        return true
    }
    return false
}

/** The one line that [line] and [other] are together, or null where they are not. */
private fun SheetDraft.joined(line: Line, other: Line): Line? {
    if (other.kind != line.kind || !looksLike(line.stroke, other.stroke)) return null
    if (line.hasEnd(other.start) && line.hasEnd(other.end)) return line
    val meeting = line.touchPoint(other)
    val staysApart = other.start == other.end || (meeting != null && jointAt(meeting).isJunction)
    return if (staysApart) null else line.joined(other)
}
