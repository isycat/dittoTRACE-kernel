package dittotrace.board.channels

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Conductor
import dittotrace.board.Footprint
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.ItemKey
import dittotrace.board.NetItem
import dittotrace.board.Nets
import dittotrace.board.Zone
import dittotrace.board.members
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.RuleCondition
import dittotrace.board.rules.RuleMemo
import dittotrace.board.rules.RuleQuestion
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PlacedItem
import dittotrace.geometry.Box
import dittotrace.model.Layer
import dittotrace.model.LibraryId
import dittotrace.model.Uuid
import dittotrace.model.matchesWildcards

/** What is asked about one state of a board while its channels are looked at, worked out once. */
internal class ChannelBoard(val facts: BoardFacts) {
    val board: Board get() = facts.board
    private val memo = RuleMemo(facts)

    val footprints: List<Int> = ArrayList<Int>().also { list ->
        board.items.forEach { handle, item -> if (item is Footprint) list += handle }
    }

    /** The handle of the group or generator that each item is in. */
    private val holders: Map<Uuid, Int> by lazy {
        HashMap<Uuid, Int>().also { map -> board.items.forEach { handle, item -> item.members.forEach { map[it] = handle } } }
    }

    /** The footprints with a pad on each net. */
    val owners: Map<Int, List<Int>> by lazy {
        val map = HashMap<Int, MutableList<Int>>()
        for (handle in footprints) for (net in nets(handle)) map.getOrPut(net) { ArrayList() } += handle
        map
    }

    /** The tracks and vias on each net. */
    val conductors: Map<Int, List<Int>> by lazy {
        val map = HashMap<Int, MutableList<Int>>()
        board.items.forEach { handle, item ->
            if (item is Conductor &&
                item.net != Nets.NONE
            ) {
                map.getOrPut(item.net) { ArrayList() } += handle
            }
        }
        map
    }

    /** The footprints that use each part of the library. */
    val twins: Map<LibraryId, List<Int>> by lazy { footprints.groupBy { footprint(it).source } }

    /** The footprints on each sheet or on one below it, by the path of the sheet without the last slash. */
    val partsOfSheets: Map<String, Set<Int>> by lazy {
        val map = HashMap<String, MutableSet<Int>>()
        for (handle in footprints) {
            var sheet: String? = footprint(handle).origin.sheetName.removeSuffix("/")
            while (sheet != null) {
                map.getOrPut(sheet) { LinkedHashSet() } += handle
                sheet = if ('/' in sheet) sheet.substringBeforeLast('/') else null
            }
        }
        map
    }

    fun footprint(handle: Int): Footprint = board.items[handle] as Footprint

    /** The nets that the footprint at [handle] has pads on. */
    fun nets(handle: Int): Set<Int> = footprint(handle).pads.mapNotNullTo(LinkedHashSet()) { pad -> pad.net.takeIf { it != Nets.NONE } }

    fun nets(parts: Collection<Int>): Set<Int> = parts.flatMapTo(HashSet(), ::nets)

    fun placed(handle: Int): PlacedItem? = facts.view[ItemKey(handle)]

    /** The group or generator that the item is in. */
    fun holder(handle: Int): Int? = holders[board.items[handle].id]

    /** The groups that the item is in, the innermost first. */
    fun groupsAround(handle: Int): Sequence<Int> =
        generateSequence(holder(handle), ::holder).take(MOST_NESTED).filter { board.items[it] is Group }

    /** What is in the group and in those in it. Generators count as one item. A group that is made just now has none. */
    fun contents(group: Int): Set<Int> {
        val found = LinkedHashSet<Int>()
        val seen = hashSetOf(group)
        fun add(within: Int) {
            for (id in board.items.find(within)?.members.orEmpty()) {
                val handle = board.handles[id] ?: continue
                if (board.items[handle] !is Group) {
                    found += handle
                } else if (seen.add(handle)) {
                    add(handle)
                }
            }
        }
        add(group)
        return found
    }

    fun holds(condition: RuleCondition, item: PlacedItem): Boolean =
        condition.holds(RuleQuestion(memo, item, item, item.layers.firstOrNull() ?: Layer.UNDEFINED))

    fun box(handle: Int): Box? = when (val item = board.items[handle]) {
        is Footprint -> (placed(handle) as? FootprintItem)?.form?.boxWithoutTexts
        is Generator -> item.members.mapNotNull { id -> board.handles[id]?.let(::box) }.reduceOrNull(Box::merged)
        else -> placed(handle)?.box
    }

    private companion object {
        const val MOST_NESTED = 100
    }
}

/** Whether the item is part of the wiring: a track, a via or something drawn in copper. */
internal val BoardItem.isWiring: Boolean get() = this is Conductor || (this is NetItem && this !is Zone && layers.copper.isNotEmpty())

/** Whether the net is one of the parts alone, or joins them to no more than one other. */
internal fun ChannelBoard.isOwnNet(net: Int, parts: Set<Int>): Boolean = owners[net].orEmpty().count { it !in parts } <= 1

/** The groups that have the name, in which * and ? stand for other letters. */
internal fun ChannelBoard.groupsNamed(name: String): List<Int> {
    val found = ArrayList<Int>()
    board.items.forEach { handle, item -> if (item is Group && matchesWildcards(name, item.name)) found += handle }
    return found
}

internal fun ChannelBoard.isMade(handle: Int): Boolean = holder(handle)?.let { board.items[it] is Generator } == true

/** The boxes around the items, footprints without their texts. */
internal fun ChannelBoard.boxes(items: Collection<Int>, margin: Int): List<Box> = items.mapNotNull { box(it)?.inflated(margin) }
