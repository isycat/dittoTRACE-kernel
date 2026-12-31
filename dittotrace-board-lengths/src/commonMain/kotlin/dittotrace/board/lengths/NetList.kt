package dittotrace.board.lengths

import dittotrace.board.Net
import dittotrace.board.Nets
import dittotrace.board.connectivity.Node
import dittotrace.board.rules.BoardFacts
import dittotrace.board.rules.RuleSettings
import dittotrace.board.view.FootprintItem
import dittotrace.work.mapInParallel

/** How far the net with the handle [net] is: how many [pads] it has, how many connections are still [missing], and what its tracks come to. */
class NetState(val net: Int, private val own: Net, val netClass: String, val pads: Int, val missing: Int, val length: RouteLength) {
    val name: String get() = own.name

    /** The chain of nets that it is part of, or an empty text. */
    val chain: String get() = own.chain

    /** Whether all pads are joined. A net with one pad has nothing to join. */
    val isWhole: Boolean get() = missing == 0

    val connections: Int get() = maxOf(0, pads - 1)
}

/**
 * How far a chain of [nets] is. It is measured from end to end where there is one way between its ends, and otherwise all that is
 * there is added up. Both have the parts between the nets in them.
 */
class ChainState(val name: String, val nets: List<NetState>, val route: ChainRoute, bridging: RouteLength) {
    val length: Double = if (route.isWhole) route.length else nets.sumOf { it.length.total } + bridging.total
    val delay: Double = if (route.isWhole) route.delay else nets.sumOf { it.length.delay } + bridging.delay
    val isWhole: Boolean get() = nets.all { it.isWhole }
}

/** All nets of a board by name, and the chains of them, with their lengths and what is still to be routed. */
class NetList private constructor(
    private val facts: BoardFacts,
    private val settings: RuleSettings,
    private val byNet: Map<Int, NetState>,
) {
    constructor(facts: BoardFacts, settings: RuleSettings) : this(facts, settings, states(facts, settings, emptyMap()))

    val nets: List<NetState> = byNet.values.sortedWith(compareBy({ it.name }, { it.net }))

    val chains: List<ChainState> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val meter = ChainMeter(facts, RouteMeter(facts, settings))
        meter.chains.keys.sorted().map { chain ->
            ChainState(chain, nets.filter { it.chain == chain }, meter.route(chain), meter.bridging(chain))
        }
    }

    private val chainsByName by lazy(LazyThreadSafetyMode.PUBLICATION) { chains.associateBy { it.name } }

    /** The chain that the net of [state] is part of, or null. */
    fun chainOf(state: NetState): ChainState? = if (state.chain.isEmpty()) null else chainsByName[state.chain]

    operator fun get(net: Int): NetState? = byNet[net]

    /** The list for a later state of the board, where only nets that changed are measured again. */
    fun after(newer: BoardFacts): NetList {
        val before = facts.board
        val now = newer.board
        val isSameGround = before.stackup == now.stackup && before.layers == now.layers
        if (!isSameGround) return NetList(newer, settings)
        val touched = newer.netsTouchedSince(facts)
        val kept = byNet.filter { (net, state) ->
            net !in touched && now.nets.table.find(net) == before.nets[net] && newer.netClass(net).name == state.netClass
        }
        return NetList(newer, settings, states(newer, settings, kept))
    }

    private companion object {
        fun states(facts: BoardFacts, settings: RuleSettings, kept: Map<Int, NetState>): Map<Int, NetState> {
            val meter = RouteMeter(facts, settings)
            val all = facts.board.nets.table.handles.filter { it != Nets.NONE }
            val wanted = all.filter { it !in kept }
            val made = mapInParallel(wanted.size) { state(facts, meter, wanted[it]) }.associateBy { it.net }
            return all.associateWith { kept[it] ?: made.getValue(it) }
        }

        private fun state(facts: BoardFacts, meter: RouteMeter, net: Int): NetState {
            val wiring = facts.connectivity.value.wiring(net)
            val pads = wiring.clusters.sumOf { cluster -> cluster.nodes.filterIsInstance<Node.PadNode>().distinctBy { it.key }.size }
            return NetState(net, facts.board.nets[net], facts.netClass(net).name, pads, wiring.gaps.size, meter.netLength(net))
        }
    }
}

/** The nets with items that are not as they were in [older], or that are joined to such. */
fun BoardFacts.netsTouchedSince(older: BoardFacts): Set<Int> {
    val nets = HashSet<Int>()
    val now = connectivity.value
    val before = older.connectivity.value
    now.forEachChangedNet(before) { nets += it }
    view.changesSince(older.view) { handle, old, new ->
        for (state in listOfNotNull(old, new)) {
            nets += state.net
            (state as? FootprintItem)?.parts?.forEach { nets += it.net }
        }
        for (state in listOf(before, now)) {
            for (node in state.nodesOfItem(handle)) state.neighbours(node).forEach { nets += it.net }
        }
    }
    return nets
}
