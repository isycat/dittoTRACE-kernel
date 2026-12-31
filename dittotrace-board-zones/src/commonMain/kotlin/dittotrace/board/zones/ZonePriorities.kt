package dittotrace.board.zones

import dittotrace.board.Board
import dittotrace.board.Zone
import dittotrace.board.view.BoardView
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.Box
import dittotrace.geometry.BoxTree
import dittotrace.geometry.JoinedSets
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.RowIndex
import dittotrace.geometry.collides
import dittotrace.geometry.forgetArcs
import dittotrace.geometry.intersect
import dittotrace.model.LayerSet
import dittotrace.work.mapInParallel
import kotlin.math.abs

/** Two zones are alike in what they would join if their counts differ by less than this share. */
private const val ALIKE = 0.2

/**
 * The board of [view] with the priorities of its zones set by what they are for: where two overlap, the one with more pads and vias
 * of its net there goes first, and the smaller one if that does not tell. Zones of one net that overlap get the same priority.
 */
fun prioritized(view: BoardView): Board = Prioritizing(view).board()

private class Prioritizing(private val view: BoardView) {
    private val zones = ArrayList<ZoneItem>()
    private val ends = ArrayList<PlacedItem>()

    init {
        view.forEach { item ->
            when {
                item is ZoneItem && item.parent == null && !item.isRuleArea && item.item.teardrop == null && item.isOnCopper ->
                    zones +=
                        item
                item is PadItem || item is ViaItem -> ends += item
            }
        }
    }

    private val ZoneItem.isOnCopper get() = layers.intersects(LayerSet.ALL_COPPER)
    private val endTree = BoxTree.of(ends.map { placeOf(it).let { p -> Box(p.x, p.y, p.x, p.y) } })
    private val before: List<Int> = zones.map { it.item.priority }

    private fun placeOf(end: PlacedItem): Point = if (end is PadItem) end.placed.at else (end as ViaItem).item.at

    private fun netOf(end: PlacedItem): Int = if (end is PadItem) end.net else (end as ViaItem).net

    fun board(): Board {
        val pairs = overlaps()
        val groups = JoinedSets(zones.size)
        val strangers = pairs.filter { (a, b) ->
            val differ = zones[a].net != zones[b].net
            if (!differ) groups.join(a, b)
            differ
        }
        val orders = mapInParallel(strangers.size) { listOfNotNull(firstOf(strangers[it])) }.flatten()
        val after = if (orders.isEmpty()) before else ordered(orders)
        val ofGroup = IntArray(zones.size)
        for (i in zones.indices) groups.find(i).let { ofGroup[it] = maxOf(ofGroup[it], after[i]) }
        val changed = zones.indices.filter { ofGroup[groups.find(it)] != before[it] }
        if (pairs.isEmpty() || changed.isEmpty()) return view.board
        return view.board.edited {
            for (i in changed) set(zones[i].key.handle, zones[i].item.copy(priority = ofGroup[groups.find(i)]))
        }
    }

    private fun overlaps(): List<Pair<Int, Int>> = buildList {
        val tree = BoxTree.of(zones.map { it.box })
        for ((i, zone) in zones.withIndex()) {
            tree.forEach(zone.box) { if (it > i && zone.overlaps(zones[it])) add(i to it) }
        }
    }

    private fun ZoneItem.overlaps(other: ZoneItem): Boolean =
        (layers and other.layers).intersects(LayerSet.ALL_COPPER) && outline.collides(other.outline, 0)

    /** The two zones with the one that goes first in front, or null where it does not matter. */
    private fun firstOf(pair: Pair<Int, Int>): Pair<Int, Int>? {
        val (a, b) = pair
        val shared = zones[a].plainOutline().also { it.intersect(zones[b].plainOutline()) }
        if (shared.isEmpty()) return null
        val layers = zones[a].layers and zones[b].layers and LayerSet.ALL_COPPER
        val index = RowIndex(shared)
        var ofA = 0
        var ofB = 0
        endTree.forEach(shared.box) {
            val end = ends[it]
            val net = netOf(end)
            val isOfOne = net == zones[a].net || net == zones[b].net
            if (isOfOne && end.layers.intersects(layers) && index.contains(placeOf(end), 0)) {
                if (net == zones[a].net) ofA++ else ofB++
            }
        }
        val isClear = abs(ofA - ofB) >= ALIKE * maxOf(ofA, ofB) && ofA != ofB
        val lead = if (isClear) ofA.compareTo(ofB) else zones[b].outline.area.compareTo(zones[a].outline.area)
        return if (lead == 0) {
            null
        } else if (lead > 0) {
            pair
        } else {
            b to a
        }
    }

    private fun ZoneItem.plainOutline(): PolygonSet = outline.copy().also { it.forgetArcs() }

    /** New priorities by [orders], each a zone and one that comes after it, and by the old ones where those leave a choice. */
    private fun ordered(orders: List<Pair<Int, Int>>): List<Int> {
        val after = List(zones.size) { ArrayList<Int>() }
        val waits = IntArray(zones.size)
        for ((first, second) in orders) {
            after[first] += second
            waits[second]++
        }
        val byPriority = zones.indices.sortedBy { before[it] }
        val rank = IntArray(zones.size).also { for ((i, zone) in byPriority.withIndex()) it[zone] = i }
        val ready = BooleanArray(zones.size) { waits[byPriority[it]] == 0 }
        val done = BooleanArray(zones.size)
        val order = ArrayList<Int>()
        var from = ready.indexOf(true)
        while (from in ready.indices) {
            if (!ready[from]) {
                from++
                continue
            }
            ready[from] = false
            val zone = byPriority[from]
            done[zone] = true
            order += zone
            for (next in after[zone]) {
                if (--waits[next] == 0) {
                    ready[rank[next]] = true
                    from = minOf(from, rank[next])
                }
            }
        }
        // Zones that go before each other in a ring.
        byPriority.filterTo(order) { !done[it] }
        return MutableList(zones.size) { 0 }.also { for ((i, zone) in order.withIndex()) it[zone] = order.size - 1 - i }
    }
}
