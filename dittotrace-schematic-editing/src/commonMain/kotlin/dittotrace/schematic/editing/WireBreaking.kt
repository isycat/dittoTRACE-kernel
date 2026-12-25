package dittotrace.schematic.editing

import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.schematic.BusEntry
import dittotrace.schematic.Junction
import dittotrace.schematic.Line
import dittotrace.schematic.connectionPoints
import dittotrace.schematic.isWired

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
