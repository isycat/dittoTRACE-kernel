package dittotrace.board.checks

import dittotrace.board.lengths.ChainMeter
import dittotrace.board.lengths.ChainRoute
import dittotrace.board.lengths.RouteLength
import dittotrace.board.lengths.RouteMeter
import dittotrace.board.lengths.netsTouchedSince
import dittotrace.board.rules.Constraint
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.board.rules.Rule
import dittotrace.board.rules.canChangeOthers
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
    private val meter: ChainMeter,
) {
    /** The nets that each rule is about, by name. */
    val byRule: Map<Rule, List<NetRoute>> = LinkedHashMap<Rule, ArrayList<NetRoute>>().also { map ->
        for (routes in byNet.values) for ((rule, route) in routes) map.getOrPut(rule) { ArrayList() } += route
        for (routes in map.values) routes.sortWith(compareBy({ scope.facts.netName(it.net) }, { it.net }))
    }

    fun chain(name: String): ChainRoute = chains.getValue(name).value

    /** What the parts between the nets of the chain add to it. */
    fun bridging(chain: String): RouteLength = meter.bridging(chain)

    /** What [route] is compared by where nets are to be equally long: its length or its delay, or those of its whole chain. */
    fun amountOf(route: NetRoute, constraint: Constraint): Double {
        val chain = if (constraint.followsChains) scope.board.nets[route.net].chain else ""
        if (chain.isEmpty()) return if (constraint.isTime) route.length.delay else route.length.total
        return meter.whole(chain).let { if (constraint.isTime) it.delay else it.length }
    }

    /** Whether [net] is routed, and what it is compared with the rest of its chain by too. */
    fun isWhole(net: Int, constraint: Constraint): Boolean {
        val chain = if (constraint.followsChains) scope.board.nets[net].chain else ""
        return (meter.chains[chain] ?: listOf(net)).all { scope.connectivity.wiring(it).gaps.isEmpty() }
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

        /** Those of the nets in [among] alone where that is given. */
        fun of(scope: CheckScope, older: CheckScope?, among: Set<Int>? = null): Routes {
            val kinds = KINDS.filter(scope.book::has)
            val meter = ChainMeter(scope.facts, RouteMeter(scope.facts, scope.settings))
            if (kinds.isEmpty()) return Routes(scope, emptyMap(), emptyMap(), meter)
            val touched = older?.takeIf {
                kinds.none { scope.book.canChangeOthers(it, scope.changed, isByNet = true) }
            }?.let { scope.facts.netsTouchedSince(it.facts) }
            val itemsOf = itemsByNet(scope, touched ?: among)
            val nets = itemsOf.keys.sorted()
            val made =
                mapInParallel(nets.size, { Judge(scope.book) }) { judge, i -> measured(scope, judge, kinds, itemsOf.getValue(nets[i])) }
            val kept = if (older == null || touched == null) emptyMap() else older.routes.byNet.filterKeys { it !in touched }
            val keptChains = if (older == null || touched == null) emptyMap() else keptChains(scope, older, touched)
            val chains = meter.chains.keys.associateWith { chain -> keptChains[chain] ?: lazy { meter.route(chain) } }
            return Routes(scope, kept + nets.indices.associate { nets[it] to made[it] }, chains, meter)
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
    }
}

/** The layer that an item of a net counts to where rules ask for one. */
internal val PlacedItem.mainLayer: Layer get() = (this as? TrackItem)?.item?.layer ?: layers.copperStack().firstOrNull() ?: Layer.UNDEFINED
