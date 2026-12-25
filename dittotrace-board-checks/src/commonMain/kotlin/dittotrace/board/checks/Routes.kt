package dittotrace.board.checks

import dittotrace.board.lengths.ChainRoute
import dittotrace.board.lengths.RouteLength
import dittotrace.board.lengths.RouteMeter
import dittotrace.board.lengths.chainBridges
import dittotrace.board.lengths.totalLength
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.board.rules.Rule
import dittotrace.board.rules.canChangeOthers
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.model.Layer
import dittotrace.model.copperStack
import dittotrace.work.mapInParallel

/** What of a net a rule asks the length of. */
internal class NetRoute(val net: Int, val items: List<PlacedItem>, val length: RouteLength)

/** How long the nets of a board are, for each rule that asks about them. */
internal class Routes private constructor(
    private val scope: CheckScope,
    private val byNet: Map<Int, Map<Rule, NetRoute>>,
    private val chains: Map<String, Lazy<ChainRoute>>,
) {
    /** The nets that each rule is about, by name. */
    val byRule: Map<Rule, List<NetRoute>> = LinkedHashMap<Rule, ArrayList<NetRoute>>().also { map ->
        for (routes in byNet.values) for ((rule, route) in routes) map.getOrPut(rule) { ArrayList() } += route
        for (routes in map.values) routes.sortWith(compareBy({ scope.facts.netName(it.net) }, { it.net }))
    }

    fun chain(name: String): ChainRoute = chains.getValue(name).value

    /** How much the parts between the nets of the chain add to it, and the delay of that. */
    fun bridging(chain: String): Pair<Double, Double> {
        val length = chainBridges(chainItems(scope, chain).filterIsInstance<PadItem>()).totalLength()
        return length to bridgeDelay(scope, chain) * length / MILLIMETRE
    }

    companion object {
        private val KINDS = listOf(
            ConstraintKind.LENGTH,
            ConstraintKind.CHAIN_LENGTH,
            ConstraintKind.STUB_LENGTH,
            ConstraintKind.RETURN_PATH,
            ConstraintKind.SKEW,
            ConstraintKind.VIA_COUNT,
        )
        private const val MILLIMETRE = 1e6

        fun of(scope: CheckScope, older: CheckScope?): Routes {
            val kinds = KINDS.filter(scope.book::has)
            if (kinds.isEmpty()) return Routes(scope, emptyMap(), emptyMap())
            val touched = older?.takeIf {
                kinds.none { scope.book.canChangeOthers(it, scope.changed, isByNet = true) }
            }?.let { touchedNets(scope, it) }
            val itemsOf = itemsByNet(scope, touched)
            val nets = itemsOf.keys.sorted()
            val made =
                mapInParallel(nets.size, { Judge(scope.book) }) { judge, i -> measured(scope, judge, kinds, itemsOf.getValue(nets[i])) }
            val kept = if (older == null || touched == null) emptyMap() else older.routes.byNet.filterKeys { it !in touched }
            val keptChains = if (older == null || touched == null) emptyMap() else keptChains(scope, older, touched)
            val names = scope.board.nets.table.items.map { it.chain }.filter { it.isNotEmpty() }.distinct()
            val chains = names.associateWith { chain -> keptChains[chain] ?: lazy { chainRoute(scope, chain) } }
            return Routes(scope, kept + nets.indices.associate { nets[it] to made[it] }, chains)
        }

        private fun itemsByNet(scope: CheckScope, touched: Set<Int>?): Map<Int, List<PlacedItem>> {
            val itemsOf = HashMap<Int, ArrayList<PlacedItem>>()
            scope.view.forEach { item ->
                val isPart = item is TrackItem || item is ViaItem || item is PadItem
                val isWanted = isPart && item.layers.intersects(scope.copper) && (touched == null || item.net in touched)
                if (isWanted) itemsOf.getOrPut(item.net) { ArrayList() } += item
            }
            return itemsOf
        }

        /** The chains that are known and have none of the [touched] nets. */
        private fun keptChains(scope: CheckScope, older: CheckScope, touched: Set<Int>): Map<String, Lazy<ChainRoute>> {
            val names = touched.mapTo(HashSet()) { scope.board.nets[it].chain }
            return older.routes.chains.filter { (name, route) -> name !in names && route.isInitialized() }
        }

        /** The nets with items that are not as they were, or that are joined to such. */
        private fun touchedNets(scope: CheckScope, older: CheckScope): Set<Int> {
            val nets = HashSet<Int>()
            scope.connectivity.forEachChangedNet(older.connectivity) { nets += it }
            scope.view.changesSince(older.view) { handle, before, after ->
                for (state in listOfNotNull(before, after)) {
                    nets += state.net
                    (state as? FootprintItem)?.parts?.forEach { nets += it.net }
                }
                for (state in listOf(older, scope)) {
                    for (node in state.connectivity.nodesOfItem(handle)) state.connectivity.neighbours(node).forEach { nets += it.net }
                }
            }
            return nets
        }

        private fun measured(scope: CheckScope, judge: Judge, kinds: List<ConstraintKind>, items: List<PlacedItem>): Map<Rule, NetRoute> {
            val sets = LinkedHashMap<Rule, LinkedHashSet<PlacedItem>>()
            for (item in items) {
                for (kind in kinds) {
                    val rule = judge.verdict(kind, item, null, item.mainLayer).rule ?: continue
                    sets.getOrPut(rule) { LinkedHashSet() } += item
                }
            }
            val meter = RouteMeter(scope.facts, scope.settings)
            return sets.mapValues { (_, own) ->
                val sorted = own.sortedBy { it.item.id }
                val net = sorted.first().net
                NetRoute(net, sorted, meter.measureJoined(sorted.mapNotNull(meter::partOf), meter.profileOf(net)))
            }
        }

        private fun chainItems(scope: CheckScope, chain: String): List<PlacedItem> {
            val items = ArrayList<PlacedItem>()
            scope.view.forEach { item ->
                val isPart = item is TrackItem || item is ViaItem || item is PadItem
                if (isPart && scope.board.nets[item.net].chain == chain) items += item
            }
            return items
        }

        private fun chainRoute(scope: CheckScope, chain: String): ChainRoute {
            val nets = scope.board.nets.table.items.filter { it.chain == chain }
            return ChainRoute.of(
                chainItems(scope, chain),
                nets.firstNotNullOfOrNull { it.firstEnd },
                nets.firstNotNullOfOrNull { it.lastEnd },
                RouteMeter(scope.facts, scope.settings),
                bridgeDelay(scope, chain),
            )
        }

        /** The delay for each millimetre of a part between two nets of the chain, in attoseconds. */
        private fun bridgeDelay(scope: CheckScope, chain: String): Double {
            val meter = RouteMeter(scope.facts, scope.settings)
            val nets = scope.board.nets.table.handles.filter { scope.board.nets[it].chain == chain }
            return nets.firstNotNullOfOrNull(meter::profileOf)?.bridgeDelay?.toDouble() ?: 0.0
        }
    }
}

/** The layer that an item of a net counts to where rules ask for one. */
internal val PlacedItem.mainLayer: Layer get() = (this as? TrackItem)?.item?.layer ?: layers.copperStack().firstOrNull() ?: Layer.UNDEFINED
