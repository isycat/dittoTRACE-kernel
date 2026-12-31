package dittotrace.autorouting

import dittotrace.board.connectivity.Gap
import dittotrace.board.connectivity.NetWiring
import dittotrace.board.connectivity.Node
import dittotrace.board.rules.RuleBook
import dittotrace.geometry.JoinedSets
import dittotrace.geometry.squaredDistanceTo
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.copperStack

/**
 * Where no vias can be put in, pieces of a net can only be joined if they are on the same layer, or if others lead from one to the other,
 * such as pads that go through the board. That is known without looking for any way. Tracks can be on [open] layers, or on all where that
 * is null.
 */
internal class Sides(book: RuleBook, open: LayerSet?) {
    private val open: LayerSet = open ?: LayerSet.of(book.facts.board.layers.enabled.copperStack())

    /** The layers of the zones of each net, which can join things there too once they are filled anew. */
    private val zones: Map<Int, LayerSet> = book.facts.zones.filter { it.item.rule == null }.groupBy { it.net }
        .mapValues { (_, all) -> all.map { it.layers }.reduce(LayerSet::or) }

    /** The pieces of [wiring] that may come to be joined, for each node the number of one of them. */
    private fun groupsOf(wiring: NetWiring): Map<Node, Int> {
        val clusters = wiring.clusters
        val on = zones[wiring.net]?.or(open) ?: open
        val sets = JoinedSets(clusters.size)
        val firsts = HashMap<Layer, Int>()
        clusters.forEachIndexed { i, cluster ->
            for (layer in cluster.nodes.map { it.layers }.reduce(LayerSet::or) and on) sets.join(firsts.getOrPut(layer) { i }, i)
        }
        return numbered(wiring) { sets.find(it) }
    }

    private fun numbered(wiring: NetWiring, numberOf: (Int) -> Int): Map<Node, Int> = buildMap {
        wiring.clusters.forEachIndexed { i, cluster -> for (node in cluster.nodes) put(node, numberOf(i)) }
    }

    fun isAcross(wiring: NetWiring, gap: Gap): Boolean = groupsOf(wiring).let { it[gap.from.node] != it[gap.to.node] }

    /** Those of the [gaps] of [wiring] that can be closed, and others for what they would have joined by way of what is out of reach. */
    fun gapsWithin(wiring: NetWiring, gaps: List<Gap>): List<Gap> {
        val groups = groupsOf(wiring)
        val (near, across) = gaps.partition { groups[it.from.node] == groups[it.to.node] }
        if (across.isEmpty()) return gaps
        val numbers = numbered(wiring) { it }
        val joined = JoinedSets(wiring.clusters.size)
        fun isNew(gap: Gap) = joined.join(numbers.getValue(gap.from.node), numbers.getValue(gap.to.node))
        near.forEach(::isNew)
        val ends = across.flatMap { listOf(it.from, it.to) }.distinct().groupBy { groups[it.node] }.values
        val others = ends.flatMap { all -> all.flatMapIndexed { i, from -> all.drop(i + 1).map { Gap(from, it) } } }
        return near + others.sortedBy { it.from.at.squaredDistanceTo(it.to.at) }.filter(::isNew)
    }
}
