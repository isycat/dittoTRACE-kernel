package dittotrace.board.sync

import dittotrace.board.Footprint
import dittotrace.board.Nets
import dittotrace.model.Uuid

/** What became of the nets of a board whose pads were put on others: where copper goes that no pad holds. */
internal class RenamedNets(private val design: Design) {
    private val moves = HashMap<String, LinkedHashMap<String, Int>>()
    private val exact = HashMap<String, String>()

    /** Notes that a pad went from the net called [old] to [new]. */
    fun moved(old: String, new: String) {
        // A pad that is let go says nothing about the net it was on.
        if (new.startsWith(OPEN)) return
        moves.getOrPut(old) { LinkedHashMap() }.let { it[new] = (it[new] ?: 0) + 1 }
    }

    /**
     * Looks for nets that the schematic still has, but with none of the pads they had, as those are now all on one other net that has
     * no more than them: another net took the name, as where two change theirs. [pads] gives the footprints that there are before and after.
     */
    fun compare(before: Nets, after: Nets, pads: List<Pair<Footprint, Footprint>>) {
        if (moves.isEmpty()) return
        val old = HashMap<String, HashSet<Uuid>>()
        val new = HashMap<String, HashSet<Uuid>>()
        for ((was, now) in pads) {
            val nets = now.pads.associate { it.id to it.net }
            for (pad in was.pads) {
                val net = nets[pad.id] ?: continue
                old.getOrPut(before.name(pad.net)) { HashSet() } += pad.id
                new.getOrPut(after.name(net)) { HashSet() } += pad.id
            }
        }
        for ((name, its) in old) {
            val target = moves[name]?.keys?.singleOrNull()
            if (name !in design.nets || its.size < 2) continue
            if (target != null && new[target] == its) exact[name] = target
        }
    }

    /** What the net called [name] is called now, or null where it still is or where nothing says so. The most of its pads decide. */
    fun now(name: String): String? = if (name in design.nets) exact[name] else moves[name]?.maxByOrNull { it.value }?.key

    private companion object {
        const val OPEN = "unconnected-("
    }
}
