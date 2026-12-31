package dittotrace.schematic.editing

import dittotrace.drawing.LineStyle
import dittotrace.drawing.Stroke
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.isPointOnSegment
import dittotrace.schematic.BusEntry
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
    val lines = LinkedHashSet<Int>()
    val points = LinkedHashSet<Int>()
    for (box in takeChanged()) {
        for (handle in near(box)) {
            when (val item = find(handle)) {
                is Line -> if (item.isWired) lines += handle
                is Junction, is NoConnect -> points += handle
                else -> Unit
            }
        }
    }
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
    for (otherHandle in linesNear(line.box)) {
        val other = get(otherHandle) as Line
        if (otherHandle == handle || other.kind != line.kind || !looksLike(line.stroke, other.stroke)) continue
        if (line.hasEnd(other.start) && line.hasEnd(other.end)) {
            remove(otherHandle)
            return true
        }
        if (other.start == other.end) continue
        val joined = line.joined(other) ?: continue
        val meeting = line.touchPoint(other)
        if (meeting != null && jointAt(meeting).isJunction) continue
        remove(otherHandle)
        set(handle, joined)
        return true
    }
    return false
}

/** Ends the [line] of [handle] at [p] and gives the rest to a new one, whose handle this returns. */
internal fun SheetDraft.breakLine(handle: Int, line: Line, p: Point): Int {
    val rest = line.copy(id = newId(), start = p)
    set(handle, line.copy(end = p))
    return add(rest).also { joinGroup(rest.id, line.id) }
}

/** Breaks the wires and buses that pass [p]. Gives the handles of the new lines. */
fun SheetDraft.breakLinesAt(p: Point): List<Int> = linesNear(p.box()).mapNotNull { handle ->
    val line = get(handle) as Line
    if (!line.hasEnd(p) && p in line) breakLine(handle, line, p) else null
}

/** Breaks wires and buses at each dot and bus entry of the sheet. */
fun SheetDraft.breakLinesAtJoints() {
    val points = LinkedHashSet<Point>()
    file.items.forEach { handle, _ ->
        when (val item = find(handle)) {
            is Junction -> points += item.at
            is BusEntry -> if (!item.joinsBuses) points += listOf(item.at, item.end)
            else -> Unit
        }
    }
    for (p in points.sorted()) breakLinesAt(p)
}

/** Puts a dot at [p] and breaks the lines that pass it. */
fun SheetDraft.addJunction(p: Point): Int = add(Junction(newId(), p)).also { breakLinesAt(p) }

/** The points at which items of [handles] meet others or could: where they are connected, and what ends on lines among them. */
internal fun SheetDraft.meetingPoints(handles: Collection<Int>): List<Point> {
    val points = HashSet<Point>()
    for (handle in handles) {
        val item = find(handle) ?: continue
        points += file.connectionPoints(item)
        if (item !is Line || !item.isWired) continue
        for (other in near(item.box)) for (p in file.connectionPoints(get(other))) if (p in item) points += p
    }
    return points.sorted()
}

/** Where dots are missing on items of [handles]. */
fun SheetDraft.missingJunctions(handles: Collection<Int>): List<Point> = meetingPoints(handles).filter { jointAt(it).needsDot }

fun SheetDraft.addMissingJunctions(handles: Collection<Int>): Unit = missingJunctions(handles).forEach { addJunction(it) }

/** Takes the part from [a] to [b] out of a wire that goes through both. A wire that ends at both stays. */
internal fun SheetDraft.cutWire(a: Point, b: Point): Boolean {
    if (a == b) return false
    for (handle in linesNear(Box.ofCorners(a, b))) {
        val line = get(handle) as Line
        if (line.kind != Line.Kind.WIRE || a !in line || b !in line || (line.hasEnd(a) && line.hasEnd(b))) continue
        val first = if ((a - line.start).dot(line.end - line.start) < (b - line.start).dot(line.end - line.start)) a else b
        val second = if (first == a) b else a
        val rest = if (second == line.end) null else line.copy(id = newId(), start = second)
        if (first == line.start) {
            set(handle, line.copy(start = second))
        } else {
            set(handle, line.copy(end = first))
            if (rest != null) add(rest).also { joinGroup(rest.id, line.id) }
        }
        return true
    }
    return false
}

/**
 * Cuts wires that run across what is at [handles], as one through both pins of a resistor. An item that a wire passes at
 * more than two points does not cut it, nor does one of the lines in [kept] get cut.
 */
internal fun SheetDraft.cutWiresUnder(handles: Collection<Int>, kept: Set<Int> = emptySet()) {
    for (handle in handles) {
        val item = find(handle) ?: continue
        if (item is Line) continue
        val points = file.connectionPoints(item)
        if (points.size < 2) continue
        for (lineHandle in linesNear(points.fold(Box.EMPTY) { box, p -> box.merged(p) })) {
            if (lineHandle in kept) continue
            val line = find(lineHandle) as? Line ?: continue
            val on = points.filter { it in line }
            if (on.size == 2) cutWire(on[0], on[1])
        }
    }
}
