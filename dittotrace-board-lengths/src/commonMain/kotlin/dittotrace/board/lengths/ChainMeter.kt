package dittotrace.board.lengths

import dittotrace.board.Nets
import dittotrace.board.rules.BoardFacts
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem

/** Measures the chains of nets on the board of [facts], with the parts such as resistors that signals go through on their way. */
class ChainMeter(private val facts: BoardFacts, private val meter: RouteMeter) {
    private val nets = facts.board.nets

    /** The nets of each chain, by its name. */
    val chains: Map<String, List<Int>> =
        nets.table.handles.asSequence().filter { nets[it].chain.isNotEmpty() }.groupBy { nets[it].chain }

    private val items: Map<String, List<PlacedItem>> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val found = HashMap<String, ArrayList<PlacedItem>>()
        facts.view.forEach { item ->
            val isPart = item is TrackItem || item is ViaItem || item is PadItem
            val chain = if (isPart && item.net != Nets.NONE) nets[item.net].chain else ""
            if (chain.isNotEmpty()) found.getOrPut(chain) { ArrayList() } += item
        }
        found
    }

    private fun itemsOf(chain: String): List<PlacedItem> = items[chain].orEmpty()

    /** The delay for each millimetre of a part between two nets of the chain, in attoseconds. */
    private fun bridgeDelay(chain: String): Double =
        chains[chain].orEmpty().firstNotNullOfOrNull(meter::profileOf)?.bridgeDelay?.toDouble() ?: 0.0

    /** What the parts between the nets of [chain] add to it. */
    fun bridging(chain: String): RouteLength {
        val length = chainBridges(itemsOf(chain).filterIsInstance<PadItem>()).totalLength()
        return RouteLength(inParts = length, delayInParts = bridgeDelay(chain) * length / RouteMeter.MILLIMETRE)
    }

    /** The way of [chain] between the pads that the design says it ends at. */
    fun route(chain: String): ChainRoute {
        val own = chains[chain].orEmpty().map(nets::get)
        val first = own.firstNotNullOfOrNull { it.firstEnd }
        val last = own.firstNotNullOfOrNull { it.lastEnd }
        return ChainRoute.of(itemsOf(chain), first, last, meter, bridgeDelay(chain))
    }

    /** All there is of [chain]: its way from end to end where there is only one, and otherwise what its nets and the parts between them come to. */
    fun whole(chain: String): ChainAmount {
        val way = route(chain)
        if (way.isWhole) return ChainAmount(way.length, way.delay)
        val all = chains[chain].orEmpty().fold(bridging(chain)) { sum, net -> sum + meter.netLength(net) }
        return ChainAmount(all.total, all.delay)
    }
}

/** How long a chain of nets is, and how long signals take through it. */
class ChainAmount(val length: Double, val delay: Double)
