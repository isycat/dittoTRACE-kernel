package dittotrace.board.rules

import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.connectivity.Node
import dittotrace.board.connectivity.route
import dittotrace.model.matchesWildcards

/**
 * The copper between pads that rules name, by a pattern for `U1-3` or for `U1`, which stands for all of its pads. Where that is
 * [isPlanned] it does not have to be laid yet: then it is all pads of the nets that have pads of both names.
 */
internal class PadRoutes(private val connectivity: Connectivity, private val isPlanned: Boolean = false) {
    private class End(val name: String, val pad: ItemKey)

    private val ends: List<End> = buildList {
        connectivity.board.items.forEach { handle, item ->
            if (item !is Footprint) return@forEach
            item.pads.forEachIndexed { i, pad ->
                val key = ItemKey(handle, ItemKey.Part.PAD, i)
                add(End("${item.reference}-${pad.number}", key))
                add(End(item.reference, key))
            }
        }
    }

    /** What is on the ways from pads that [from] fits to the one pad each of them reaches that [to] fits. */
    fun between(from: String, to: String): Set<ItemKey> {
        if (isPlanned) return planned(from, to)
        val goals = ends.filter { matchesWildcards(to, it.name) }.groupingBy { it.pad }.eachCount()
        val found = HashSet<ItemKey>()
        for (end in ends.filter { matchesWildcards(from, it.name) }) {
            val start = connectivity.nodes(end.pad).firstOrNull() ?: continue
            val reached = reachable(start).filter { it != end.pad && it in goals }
            val goal = reached.singleOrNull()?.takeIf { goals[it] == 1 } ?: continue
            connectivity.route(start, connectivity.nodes(goal).first())?.nodes?.mapTo(found) { it.key }
        }
        return found
    }

    private fun planned(from: String, to: String): Set<ItemKey> {
        fun nets(pattern: String) = ends.filter { matchesWildcards(pattern, it.name) }.mapNotNullTo(HashSet()) { netOf(it.pad) }
        val nets = nets(from) intersect nets(to)
        return ends.mapNotNullTo(HashSet()) { end -> end.pad.takeIf { netOf(it) in nets } }
    }

    private fun netOf(pad: ItemKey): Int? = connectivity.nodes(pad).firstOrNull()?.net

    /** All that copper other than zones joins to [start]. */
    private fun reachable(start: Node): Set<ItemKey> {
        val seen = hashSetOf(start)
        val open = ArrayDeque(listOf(start))
        while (open.isNotEmpty()) {
            for (next in connectivity.neighbours(open.removeFirst())) if (next !is Node.Island && seen.add(next)) open += next
        }
        return seen.mapTo(HashSet()) { it.key }
    }
}
