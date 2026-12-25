package dittotrace.schematic.editing

import dittotrace.geometry.Point
import dittotrace.geometry.hitsSegment
import dittotrace.nets.BusGroup
import dittotrace.nets.BusVector
import dittotrace.schematic.BusEntry
import dittotrace.schematic.Junction
import dittotrace.schematic.Label
import dittotrace.schematic.Line
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.Symbol
import dittotrace.schematic.isConnectedAt
import dittotrace.schematic.isWired
import kotlin.math.abs

/** What meets at a point of a sheet: how many ways lead away from it along wires and along buses, and what else is there. */
class Joint internal constructor(
    val wires: Int,
    val buses: Int,
    val hasDot: Boolean,

    /** Whether a line that is a bus goes through the point or ends there. */
    val isOnBus: Boolean,
    private val entries: Int,
    private val busEnds: Int,
) {
    val hasEntry: Boolean get() = entries > 0

    /** Whether three ways of one kind meet. */
    val isJunction: Boolean get() = wires >= FORK || buses >= FORK

    /** Whether more than one wire goes on from the end of a bus entry. */
    val entryJoinsWires: Boolean get() = hasEntry && wires >= FORK && buses == 1

    /** Whether buses would meet there without the entry too. One of them has to end: buses that only cross do not. */
    val entryJoinsBuses: Boolean get() = hasEntry && buses - entries >= FORK && busEnds > 0

    /** Whether a dot can be there. Where an entry meets one bus or one wire it says nothing. */
    val takesDot: Boolean get() = isJunction && (!hasEntry || entryJoinsWires || entryJoinsBuses)

    val needsDot: Boolean get() = takesDot && !hasDot

    private companion object {
        const val FORK = 3
    }
}

/** Whether [text] names a bus and not a single net. */
internal fun isBusName(text: String): Boolean = BusVector.parse(text) != null || BusGroup.parse(text) != null

/** The lines of one kind at a point. */
private class Ways {
    class Way(val line: Line, val direction: Point)

    val ending = ArrayList<Way>()
    val passing = ArrayList<Way>()

    /** Whether something at the point makes lines that pass count as two that end. */
    var isBroken = false
    var others = 0

    val ends: Int get() = ending.size

    val count: Int
        get() {
            val directions = ending.mapTo(HashSet()) { it.direction.packed }
            if (isBroken || ending.isNotEmpty()) {
                for (way in passing) {
                    directions += way.direction.packed
                    directions += (-way.direction).packed
                }
            }
            return directions.size + others
        }

    fun add(line: Line, p: Point) {
        if (line.start == line.end) return
        when {
            line.start == p -> ending += Way(line, direction(line.end - p))
            line.end == p -> ending += Way(line, direction(line.start - p))
            hitsSegment(p, line.start, line.end, 1) -> passing += Way(line, direction(line.end - line.start))
        }
    }

    /** Takes lines that end on others drawn alike, or go on in one, for a single line. */
    fun joinStraight() {
        if (ending.mapTo(HashSet()) { it.direction.packed }.size >= STUBS) return
        for (way in ending.toList()) {
            if (way !in ending) continue
            val along = passing.any { isInLine(it, way) }
            val opposite = ending.filter { isInLine(it, way) && it.direction != way.direction }
            if (!along && opposite.isEmpty()) continue
            if (!along) passing += way
            ending.removeAll { isInLine(it, way) }
        }
    }

    private fun isInLine(first: Way, second: Way) =
        first.line.stroke == second.line.stroke && (first.direction == second.direction || first.direction == -second.direction)

    private companion object {
        /** So many ends at one point are a cross of short lines, whose middle a pair in line must not hide. */
        const val STUBS = 3

        /** [offset] made as short as it goes. */
        fun direction(offset: Point): Point {
            var a = abs(offset.x)
            var b = abs(offset.y)
            while (b != 0) a = (a % b).also { a = b }.let { rest -> b.also { b = rest } }
            return Point(offset.x / a, offset.y / a)
        }
    }
}

/**
 * What meets at [p], without the items in [ignored]. Lines that cross there do not meet, unless something else is at the
 * point or lines [breakWhereCrossed].
 */
fun SheetDraft.jointAt(p: Point, breakWhereCrossed: Boolean = false, ignored: Set<Int> = emptySet()): Joint {
    val meeting = Meeting(this, p)
    for (handle in near(p)) if (handle !in ignored) meeting.add(get(handle))
    val wires = meeting.wires
    val buses = meeting.buses
    val isOnBus = buses.ending.isNotEmpty() || buses.passing.isNotEmpty()
    for (ways in listOf(wires, buses)) {
        if (!meeting.hasDot && !breakWhereCrossed) ways.joinStraight()
        ways.isBroken = ways.isBroken || breakWhereCrossed || meeting.entries > 0
        ways.others += meeting.entries
    }
    return Joint(wires.count, buses.count, meeting.hasDot, isOnBus, meeting.entries, buses.ends)
}

private class Meeting(private val draft: SheetDraft, private val p: Point) {
    val wires = Ways()
    val buses = Ways()
    var entries = 0
        private set
    var hasDot = false
        private set

    fun add(item: SchematicItem) {
        when (item) {
            is Line -> if (item.isWired) (if (item.kind == Line.Kind.BUS) buses else wires).add(item, p)
            is Junction -> hasDot = hasDot || item.at == p
            is BusEntry -> if (!item.joinsBuses && draft.file.isConnectedAt(item, p)) entries++
            is Symbol, is Sheet -> if (draft.file.isConnectedAt(item, p)) {
                wires.isBroken = true
                wires.others++
            }
            is Label -> if (item.at == p && item.kind != Label.Kind.DIRECTIVE) waysOf(item).isBroken = true
            else -> Unit
        }
    }

    private fun waysOf(label: Label): Ways = if (label.kind == Label.Kind.LOCAL && isBusName(label.text)) buses else wires
}
