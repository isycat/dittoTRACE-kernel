package dittotrace.board.connectivity

import dittotrace.board.Nets
import dittotrace.geometry.JoinedSets
import dittotrace.model.Table

/** Nodes that are joined to each other, in order. */
class Cluster internal constructor(val nodes: List<Node>) {
    /** The net most of the pads are on, or that of the first node on any where there are no pads. */
    val net: Int

    /** Whether the pads are on different nets. */
    val isConflicting: Boolean

    /** Whether no pad is among the nodes, so that nothing drives them. */
    val isOrphaned: Boolean

    init {
        var chosen = Nets.NONE
        var hasPad = false
        var conflicts = false
        val counts = HashMap<Int, Int>()
        for (node in nodes) {
            if (node.net == Nets.NONE) continue
            if (chosen == Nets.NONE) chosen = node.net
            if (node !is Node.PadNode || node.isFree) continue
            val count = (counts[node.net] ?: 0) + 1
            counts[node.net] = count
            if (!hasPad || count > (counts[chosen] ?: 0)) {
                hasPad = true
                chosen = node.net
            }
            if (node.net != chosen) conflicts = true
        }
        net = chosen
        isConflicting = conflicts
        isOrphaned = !hasPad
    }
}

/** What is joined on one net and what is not. It is worked out when it is first asked for. */
class NetWiring internal constructor(
    val net: Int,
    private val ids: IntArray,
    private val all: Table<Node>,
    private val links: Table<IntArray>,
) {
    /** The parts of the net that are apart, the one with the first node first. */
    val clusters: List<Cluster> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val nodes = ids.map(all::get)
        val order = nodes.indices.sortedWith { a, b -> nodes[a].compareTo(nodes[b]) }
        val places = HashMap<Int, Int>(ids.size * 2).also { map -> ids.forEachIndexed { place, id -> map[id] = place } }
        val joined = JoinedSets(ids.size)
        for (i in ids.indices) for (other in links[ids[i]]) places[other]?.let { joined.join(i, it) }
        order.groupBy(joined::find).values.map { members -> Cluster(members.map(nodes::get)) }
    }

    /** The shortest lines that would join the clusters. A zone that is joined to nothing needs none. */
    val gaps: List<Gap> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        findGaps(clusters.filterNot { it.isOrphaned && it.nodes.size == 1 && it.nodes[0] is Node.Island }, ::neighbours)
    }

    private val idOf: Map<Node, Int> by lazy(LazyThreadSafetyMode.PUBLICATION) { ids.associateBy(all::get) }

    /** All places on the net where tracks can go on, from left to right. */
    val joints: List<Joint> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        ids.map(all::get).sorted().flatMap { node -> node.joints.map { Joint(it, node) } }.sortedBy { it.at }
    }

    /** The nodes of the net that [node], one of them, is joined to. */
    private fun neighbours(node: Node): List<Node> = links[idOf.getValue(node)].map(all::get).filter { it.net == net }.sorted()

    internal companion object {
        val NONE = NetWiring(Nets.NONE, IntArray(0), Table(), Table())
    }
}
