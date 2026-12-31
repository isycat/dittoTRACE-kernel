package dittotrace.schematic.connectivity

import dittotrace.geometry.Box
import dittotrace.geometry.BoxIndex
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Segment
import dittotrace.geometry.sortByKeys
import dittotrace.model.StackedPins
import dittotrace.model.Uuid
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.Line
import dittotrace.schematic.PinType
import dittotrace.schematic.RuleArea
import dittotrace.schematic.SheetFile
import dittotrace.schematic.Symbol

/** Things of a sheet that are connected on it, by their places in [SheetWiring.items], which is also their order by id. */
class Island internal constructor(val members: IntArray, val hasWire: Boolean, val hasBusLine: Boolean)

/** A point where things meet. For each of them [ends] says which of its ends is there, 1 or 2, or 0 for one that passes. */
class Meeting internal constructor(val at: Point, val members: IntArray, val ends: ByteArray, internal val roles: Array<Role>) {
    /** What something is to the others at a point. */
    internal enum class Role {
        ANCHOR,
        WIRE,
        BUS,
        WIRE_ENTRY,
        BUS_ENTRY,

        /** A pin that is not to be connected. */
        UNCONNECTED,

        /** The end of a wire's entry that is at the bus. */
        BUS_SIDE,
        ;

        fun joins(other: Role): Boolean = JOINS[ordinal] and (1 shl other.ordinal) != 0

        private companion object {
            fun roles(vararg roles: Role) = roles.fold(0) { bits, role -> bits or (1 shl role.ordinal) }

            val JOINS = intArrayOf(
                roles(ANCHOR, WIRE, BUS, WIRE_ENTRY, BUS_ENTRY),
                roles(ANCHOR, WIRE, WIRE_ENTRY),
                roles(ANCHOR, BUS, BUS_ENTRY),
                roles(ANCHOR, WIRE),
                roles(ANCHOR, BUS, BUS_ENTRY),
                0,
                0,
            )
        }
    }
}

/** What a rule area holds, by places in [SheetWiring.items]: the things in it, and the directive labels on its edge. */
class AreaWiring internal constructor(val area: RuleArea, val members: IntArray, val directives: IntArray)

/**
 * What touches what on a sheet, wherever the sheet is shown with the same units of its symbols. It holds nothing about names,
 * so it stays the same when texts change.
 */
class SheetWiring private constructor(
    /** All that can be connected, by id. */
    val items: List<Connectable>,

    /** For each item the first of the pins that count as one with it, or itself. */
    internal val groups: IntArray,
    val islands: List<Island>,
    private val islandOf: IntArray,
    private val loose: ByteArray,
    val meetings: List<Meeting>,
    val areas: List<AreaWiring>,
    private val joinedApart: Map<Int, IntArray>,
) {
    private val meetingsOf: Array<IntArray> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val counts = IntArray(items.size)
        for (meeting in meetings) for (i in meeting.members) counts[i]++
        val lists = Array(items.size) { IntArray(counts[it]) }
        meetings.forEachIndexed { m, meeting -> for (i in meeting.members) lists[i][lists[i].size - counts[i]--] = m }
        lists
    }

    private val pinsOf: Map<Uuid, List<Int>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        items.indices.filter { items[it].kind == Connectable.Kind.PIN }.groupBy { items[it].item.id }
    }

    /** Whether texts that name nets here have variables, so that they can change while the file does not. */
    internal val hasVariables: Boolean = items.any { it.hasVariables }

    /** The places of the pins of a [symbol]. */
    fun pinsOf(symbol: Uuid): List<Int> = pinsOf[symbol].orEmpty()

    /** The place of the item with [id], or -1. */
    fun find(id: Uuid): Int = items.binarySearchBy(id) { it.id }.coerceAtLeast(-1)

    fun islandOf(item: Int): Int = islandOf[item]

    /** Whether end [end] of an item, 1 or 2, is connected to nothing. Things of one point have only the first end. */
    fun isLoose(item: Int, end: Int = 1): Boolean = loose[item].toInt() and end != 0

    /** Whether two pins are one: they have the same number at the same point, or are joined inside their symbol. */
    fun isOnePin(a: Int, b: Int): Boolean = groups[a] == groups[b]

    fun isAnyEndLoose(item: Int): Boolean = loose[item].toInt() != 0

    /** What [item] meets, with the point it does so at. */
    fun forEachMet(item: Int, visit: (other: Int, meeting: Meeting, isJoined: Boolean) -> Unit) {
        for (m in meetingsOf[item]) {
            val meeting = meetings[m]
            val own = meeting.members.indexOf(item)
            for (i in meeting.members.indices) {
                val other = meeting.members[i]
                if (other != item) visit(other, meeting, meeting.roles[own].joins(meeting.roles[i]))
            }
        }
    }

    /** What is connected to [item] with nothing between them. */
    fun neighbours(item: Int): Set<Int> {
        val found = LinkedHashSet<Int>()
        forEachMet(item) { other, _, isJoined -> if (isJoined) found += other }
        joinedApart[item]?.forEach { if (it != item) found += it }
        return found
    }

    companion object {
        private const val BOTH_ENDS = 3

        /** How far from a line a point can be and still count as on it. */
        private const val TOLERANCE = 2

        /** How near the edge of a rule area a directive label has to be to speak for it. */
        private const val EDGE_WIDTH = 5

        /** The wiring of [file], where [unitOf] says which unit of each symbol is shown. */
        fun of(file: SheetFile, unitOf: (Symbol) -> Int): SheetWiring {
            val items = mutableListOf<Connectable>()
            val areas = mutableListOf<RuleArea>()
            file.items.forEach { _, item ->
                if (item is RuleArea) areas += item
                val isSymbol = item is Symbol
                Connectable.forEach(item, if (isSymbol) unitOf(item) else 0, if (isSymbol) file.librarySymbol(item) else null, items::add)
            }
            items.sortWith { a, b -> a.id.compareTo(b.id) }
            return Builder(items, file::librarySymbol).build(areas)
        }
    }

    private class Builder(private val items: List<Connectable>, private val libraryOf: (Symbol) -> LibrarySymbol?) {
        private val sets = DisjointSets(items.size)
        private val groups = IntArray(items.size) { it }
        private val loose = ByteArray(items.size) { (if (items[it].hasTwoEnds) BOTH_ENDS else 1).toByte() }
        private val entryAtWire = ByteArray(items.size)
        private val entryAtBus = ByteArray(items.size)
        private val joinedApart = HashMap<Int, IntArray>()

        fun build(areas: List<RuleArea>): SheetWiring {
            val meetings = meetings()
            joinPins()
            for (i in items.indices) loose[i] = looseEnds(i)
            val wiredAreas = areas.map(::wired)
            for (area in wiredAreas) for (i in area.directives) loose[i] = 0
            val islandOf = IntArray(items.size)
            val islands = islands(islandOf)
            return SheetWiring(items, groups, islands, islandOf, loose, meetings, wiredAreas, joinedApart)
        }

        private fun islands(islandOf: IntArray): List<Island> {
            val numbers = IntArray(items.size) { -1 }
            val sizes = IntArray(items.size)
            var count = 0
            for (i in items.indices) {
                val root = sets.find(i)
                if (numbers[root] < 0) numbers[root] = count++
                islandOf[i] = numbers[root]
                sizes[islandOf[i]]++
            }
            val members = Array(count) { IntArray(sizes[it]) }
            for (i in items.indices) members[islandOf[i]].let { it[it.size - sizes[islandOf[i]]--] = i }
            return members.map { all ->
                Island(
                    all,
                    all.any { items[it].kind == Connectable.Kind.WIRE },
                    all.any { items[it].kind == Connectable.Kind.BUS || items[it].kind == Connectable.Kind.BUS_BUS_ENTRY },
                )
            }
        }

        private fun looseEnds(i: Int): Byte {
            val wire = entryAtWire[i].toInt()
            val bus = entryAtBus[i].toInt()
            return when (items[i].kind) {
                Connectable.Kind.JUNCTION, Connectable.Kind.NO_CONNECT -> 0
                Connectable.Kind.PIN -> if (items[i].pin?.type.let { it == PinType.NO_CONNECT || it == PinType.FREE }) 0 else loose[i]
                Connectable.Kind.BUS_BUS_ENTRY -> (BOTH_ENDS and bus.inv()).toByte()
                // One end has to be at a wire and the other at a bus.
                Connectable.Kind.BUS_WIRE_ENTRY -> when {
                    (wire and 1 != 0 && bus and 2 != 0) || (wire and 2 != 0 && bus and 1 != 0) -> 0
                    (wire or bus) and 1 != 0 -> 2
                    (wire or bus) and 2 != 0 -> 1
                    else -> BOTH_ENDS.toByte()
                }
                else -> loose[i]
            }
        }

        private fun meetings(): List<Meeting> {
            val lines = items.indices.filter { items[it].kind.isLine }
            val index = BoxIndex.of(lines.size) { i, put -> items[lines[i]].let { put(it.at, it.end) } }
            // Every end of everything: twice the place of its item, and one more for a second end.
            val count = items.indices.sumOf { if (items[it].hasTwoEnds) 2L else 1L }.toInt()
            val ends = IntArray(count)
            val points = LongArray(2 * items.size)
            var filled = 0
            for (i in items.indices) {
                ends[filled++] = 2 * i
                points[2 * i] = items[i].at.packed
                if (!items[i].hasTwoEnds) continue
                ends[filled++] = 2 * i + 1
                points[2 * i + 1] = items[i].end.packed
            }
            ends.sortByKeys(points)
            val meetings = mutableListOf<Meeting>()
            var from = 0
            while (from < count) {
                var to = from + 1
                while (to < count && points[ends[to]] == points[ends[from]]) to++
                meeting(Point(points[ends[from]]), ends, from, to, lines, index)?.let {
                    settle(it)
                    meetings += it
                }
                from = to
            }
            return meetings
        }

        private fun meeting(at: Point, ends: IntArray, from: Int, to: Int, lines: List<Int>, index: BoxIndex): Meeting? {
            var passing: MutableList<Int>? = null
            index.forEach(Box.ofCorners(at, at).inflated(TOLERANCE)) { i ->
                val line = items[lines[i]]
                if (at != line.at && at != line.end && Segment(line.at, line.end).contains(at)) {
                    passing = (passing ?: mutableListOf()).also { it += lines[i] }
                }
            }
            val passes = passing.orEmpty()
            val own = to - from
            if (own + passes.size < 2) return null
            val members = IntArray(own + passes.size) { if (it < own) ends[from + it] / 2 else passes[it - own] }
            val which = ByteArray(members.size) { if (it < own) (ends[from + it] % 2 + 1).toByte() else 0 }
            val roles = Array(members.size) { roleOf(items[members[it]]) }
            if (roles.any { it == Meeting.Role.BUS || it == Meeting.Role.BUS_ENTRY }) {
                for (i in roles.indices) {
                    if (roles[i] == Meeting.Role.WIRE_ENTRY) roles[i] = Meeting.Role.BUS_SIDE
                    if (items[members[i]].kind == Connectable.Kind.JUNCTION) roles[i] = Meeting.Role.BUS
                }
            }
            return Meeting(at, members, which, roles)
        }

        private fun roleOf(item: Connectable) = when (item.kind) {
            Connectable.Kind.WIRE -> Meeting.Role.WIRE
            Connectable.Kind.BUS -> Meeting.Role.BUS
            Connectable.Kind.BUS_WIRE_ENTRY -> Meeting.Role.WIRE_ENTRY
            Connectable.Kind.BUS_BUS_ENTRY -> Meeting.Role.BUS_ENTRY
            Connectable.Kind.PIN -> if (item.pin?.type == PinType.NO_CONNECT) Meeting.Role.UNCONNECTED else Meeting.Role.ANCHOR
            else -> Meeting.Role.ANCHOR
        }

        /** Joins what [meeting] joins, and notes which ends it leaves loose no more. */
        private fun settle(meeting: Meeting) {
            val members = meeting.members
            val first = IntArray(Meeting.Role.entries.size) { -1 }
            for (i in members.indices) meeting.roles[i].ordinal.let { if (first[it] < 0) first[it] = members[i] }
            for (i in members.indices) {
                val role = meeting.roles[i]
                for (other in Meeting.Role.entries) {
                    if (first[other.ordinal] >= 0 &&
                        role.joins(other)
                    ) {
                        sets.join(members[i], first[other.ordinal])
                    }
                }
                val end = meeting.ends[i].toInt()
                if (end == 0) continue
                val item = items[members[i]]
                if (item.kind.isEntry) {
                    for (k in members.indices) {
                        if (members[k] == members[i]) continue
                        if (meeting.roles[k] ==
                            Meeting.Role.WIRE
                        ) {
                            entryAtWire[members[i]] = (entryAtWire[members[i]].toInt() or end).toByte()
                        }
                        if (meeting.roles[k] == Meeting.Role.BUS || meeting.roles[k] == Meeting.Role.BUS_ENTRY) {
                            entryAtBus[members[i]] = (entryAtBus[members[i]].toInt() or end).toByte()
                        }
                    }
                } else if (members.any { it != members[i] && holds(item, items[it]) }) {
                    loose[members[i]] = (loose[members[i]].toInt() and end.inv()).toByte()
                }
            }
        }

        /** Whether an end of [item] is not loose where [other] is. */
        private fun holds(item: Connectable, other: Connectable): Boolean = when {
            item.kind == Connectable.Kind.PIN -> when (other.kind) {
                Connectable.Kind.PIN -> item.item !== other.item
                Connectable.Kind.NO_CONNECT, Connectable.Kind.JUNCTION, Connectable.Kind.WIRE -> true
                else -> other.kind.isLabel
            }
            item.kind == Connectable.Kind.WIRE -> other.kind != Connectable.Kind.BUS_BUS_ENTRY && other.kind != Connectable.Kind.BUS
            item.kind == Connectable.Kind.BUS -> other.kind != Connectable.Kind.PIN && other.kind != Connectable.Kind.WIRE
            item.kind.isLabel ->
                other.kind.isLabel || other.kind.isLine ||
                    other.kind == Connectable.Kind.PIN || other.kind == Connectable.Kind.NO_CONNECT
            else -> false
        }

        /** Joins the pins of a symbol that are one pin, and those that its library symbol says are joined. */
        private fun joinPins() {
            val pinsOf = LinkedHashMap<Symbol, MutableList<Int>>()
            for (i in items.indices) {
                val pin = items[i].pin
                if (pin != null && pin.type != PinType.NO_CONNECT) pinsOf.getOrPut(pin.symbol) { mutableListOf() } += i
            }
            for ((symbol, pins) in pinsOf) {
                val library = libraryOf(symbol) ?: continue
                if (pins.size < 2) continue
                val same = HashMap<Pair<String, Point?>, MutableList<Int>>()
                for (i in pins) {
                    val place = if (library.joinsPinsOfOneNumber) null else items[i].at
                    same.getOrPut(items[i].pin?.number.orEmpty() to place) { mutableListOf() } += i
                }
                for (group in same.values) if (group.size > 1) join(group, isOnePin = true)
                for (numbers in library.joinedPins) {
                    val group = pins.filter { i -> items[i].pin?.let { it.number in numbers || standsForAny(it, numbers) } == true }
                    if (group.size > 1) join(group, isOnePin = false)
                }
            }
        }

        private fun standsForAny(pin: SymbolPin, numbers: Set<String>): Boolean =
            pin.number.startsWith('[') && StackedPins.parse(pin.number).expanded().any { it in numbers }

        private fun join(group: List<Int>, isOnePin: Boolean) {
            val all = group.toIntArray()
            for (i in all) {
                if (isOnePin) groups[i] = all[0]
                sets.join(i, all[0])
                joinedApart[i] = joinedApart[i]?.plus(all) ?: all
            }
        }

        private fun wired(area: RuleArea): AreaWiring {
            val line = area.outline.line
            val region = PolygonSet(line)
            val box = line.box.inflated(EDGE_WIDTH)
            val inside = mutableListOf<Int>()
            val directives = mutableListOf<Int>()
            items.forEachIndexed { i, item ->
                if (!Box.ofCorners(item.at, item.end).inflated(widthOf(item)).intersects(box)) return@forEachIndexed
                when {
                    item.kind == Connectable.Kind.DIRECTIVE ->
                        if (line.squaredDistanceTo(item.at, outlineOnly = true) <= EDGE_WIDTH * EDGE_WIDTH) directives += i
                    item.kind.isLine -> if (region.collides(Segment(item.at, item.end), widthOf(item) / 2)) inside += i
                    region.collides(item.at) || region.collides(item.end) -> inside += i
                }
            }
            return AreaWiring(area, inside.toIntArray(), directives.toIntArray())
        }

        private fun widthOf(item: Connectable) = (item.item as? Line)?.stroke?.width ?: 0
    }
}
