package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.Net
import dittotrace.board.Pad
import dittotrace.board.sync.ChangeId.Kind
import dittotrace.model.Uuid
import dittotrace.netlist.Netlist
import dittotrace.nets.NetClasses
import dittotrace.schematic.NetChain

/** The classes of a board with those that the chains of [netlist] have, in place of what was said of chains before. */
fun NetClasses.withChainsOf(netlist: Netlist): NetClasses = copy(
    chainClasses = netlist.chains.filter { it.chainClass.isNotEmpty() }.associate { it.chain.name to it.chainClass },
    chainNetClasses = netlist.chains.filter { it.chain.netClass.isNotEmpty() }.associate { it.chain.name to it.chain.netClass },
)

/** The pads that chains end at, under their nets and whether that is the first end. [chainOf] gives the chain of a net. */
private fun Board.chainEnds(netlist: Netlist, chainOf: Map<String, String>): Map<Pair<Int, Boolean>, Uuid> {
    if (netlist.chains.isEmpty()) return emptyMap()
    val ends = HashMap<Pair<Int, Boolean>, Uuid>()
    val byReference = all<Footprint>().asReversed().associateBy { it.reference }
    for ((chain) in netlist.chains) {
        for ((isFirst, end) in listOf(true to chain.from, false to chain.to)) {
            val pad = end?.let { byReference[it.reference]?.outermostPad(it) }
            if (pad != null && chainOf[nets.name(pad.net)] == chain.name) ends[pad.net to isFirst] = pad.id
        }
    }
    return ends
}

/** This with its nets in the chains of the design, and the pads that those end at. */
internal fun Board.withChains(log: UpdateLog): Board {
    val chainOf = HashMap<String, String>()
    for ((chain) in log.design.netlist.chains) for (net in chain.nets) chainOf[net] = chain.name
    val ends = chainEnds(log.design.netlist, chainOf)
    val chainsWithEnd = ends.keys.mapTo(HashSet()) { (net, isFirst) -> chainOf[nets.name(net)] to isFirst }
    return copy(
        nets = nets.edited {
            nets.table.forEach { handle, net ->
                val wanted = chainOf[net.name].orEmpty()
                val isChosen = wanted == net.chain || log.isChosen(ChangeId(Kind.NET, net.name, "chain"))
                val chain = if (isChosen) wanted else net.chain
                if (chain != net.chain && chain.isNotEmpty()) {
                    log.wants(ChangeId(Kind.NET, net.name, "chain"), "Put net ${net.name} into the net chain '$chain'.")
                }
                if (net.chain.isNotEmpty() && chain.isEmpty()) {
                    log.warn("Net chain assignment '${net.chain}' on net '${net.name}' cleared by netlist update.")
                }
                fun end(isFirst: Boolean, old: Uuid?): Uuid? =
                    ends[handle to isFirst] ?: old.takeIf { chain == net.chain && (chain to isFirst) !in chainsWithEnd }
                val new = net.copy(chain = chain, firstEnd = end(true, net.firstEnd), lastEnd = end(false, net.lastEnd))
                if (new != net) set(handle, new)
            }
        },
    )
}

/** The pad for [end] of a chain: where several have its number, the one nearest to an edge of the footprint. */
private fun Footprint.outermostPad(end: NetChain.End): Pad? {
    val pads = placed.pads
    val box = placed.padBox
    val order = compareBy<Int>(
        { i -> pads[i].at.let { minOf(it.x - box.left, box.right - it.x, it.y - box.top, box.bottom - it.y) } },
        { i -> pads[i].pad.id },
    )
    return pads.indices.filter { pads[it].pad.number == end.number }.minWithOrNull(order)?.let { pads[it].pad }
}
