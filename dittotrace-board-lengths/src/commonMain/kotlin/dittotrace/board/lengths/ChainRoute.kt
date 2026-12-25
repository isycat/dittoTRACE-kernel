package dittotrace.board.lengths

import dittotrace.board.TrackSegment
import dittotrace.board.length
import dittotrace.board.rules.TuningProfile
import dittotrace.board.shape
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.geometry.Box
import dittotrace.geometry.BoxTree
import dittotrace.geometry.IntList
import dittotrace.geometry.Point
import dittotrace.geometry.collides
import dittotrace.geometry.rounded
import dittotrace.geometry.toReal
import dittotrace.model.Layer
import dittotrace.model.Uuid
import dittotrace.model.copperStack

/** The way of a chain of nets from its first end to its last, and what branches off. */
class ChainRoute private constructor(
    val state: State,
    val length: Double = 0.0,
    val delay: Double = 0.0,
    val stubs: List<Stub> = emptyList(),
) {
    enum class State { WHOLE, EMPTY, WITHOUT_ENDS, APART, WITH_LOOPS }

    /** What branches off [at] a place on [layer] and leads nowhere. */
    class Stub(val at: Point, val layer: Layer, val items: List<PlacedItem>, val length: Double, val delay: Double)

    val isWhole: Boolean get() = state == State.WHOLE

    private data class Spot(val at: Point, val layer: Layer)

    private class Edge(var a: Int, var b: Int, var length: Double, var delay: Double, val item: PlacedItem?, val layer: Layer) {
        fun other(end: Int) = if (end == a) b else a
    }

    private class Finder(private val meter: RouteMeter, private val profile: (Int) -> TuningProfile?) {
        private val spots = ArrayList<Spot>()
        private val numbers = HashMap<Spot, Int>()
        private val edges = ArrayList<Edge>()
        private val edgesAt = ArrayList<IntList>()
        private val spotsOf = LinkedHashMap<PadItem, List<Int>>()

        private fun spot(at: Point, layer: Layer): Int = numbers.getOrPut(Spot(at, layer)) {
            spots += Spot(at, layer)
            edgesAt += IntList()
            spots.lastIndex
        }

        private fun add(edge: Edge) {
            if (edge.a == edge.b) return
            edgesAt[edge.a].add(edges.size)
            edgesAt[edge.b].add(edges.size)
            edges += edge
        }

        private fun add(pad: PadItem) = spotsOf.getOrPut(pad) {
            (pad.item.layers and meter.copper).copperStack().map { spot(pad.placed.at, it) }
        }

        private fun add(item: TrackItem) {
            val track = item.item
            val delay = meter.partOf(item)?.let { meter.measure(listOf(it), profile(item.net)).trackDelay } ?: 0.0
            add(Edge(spot(track.start, track.layer), spot(track.end, track.layer), track.length, delay, item, track.layer))
        }

        private fun add(item: ViaItem) {
            val stack = (item.layers and meter.copper).copperStack()
            val whole = meter.partOf(item)?.let { meter.measure(listOf(it), profile(item.net)) } ?: RouteLength()
            val heights = stack.zipWithNext { upper, lower -> meter.height(upper, lower).toDouble() }
            val length = if (whole.vias > 0) whole.vias else heights.sum()
            for ((i, height) in heights.withIndex()) {
                val delay = whole.viaDelay * (if (length > 0) height / length else 1.0 / heights.size)
                add(Edge(spot(item.item.at, stack[i]), spot(item.item.at, stack[i + 1]), height, delay, item, stack[i]))
            }
        }

        private fun add(bridge: ChainBridge, delayPerMillimetre: Double) {
            add(bridge.a)
            add(bridge.b)
            val common = bridge.a.item.layers and bridge.b.item.layers
            val side = bridge.a.footprint?.layer ?: Layer.FRONT_COPPER
            val layer = (if (side in common) side else common.copperStack().firstOrNull()) ?: return
            val delay = delayPerMillimetre * bridge.length / RouteMeter.MILLIMETRE
            add(Edge(spot(bridge.a.placed.at, layer), spot(bridge.b.placed.at, layer), bridge.length, delay, null, layer))
        }

        /** Joins tracks that end on another between its ends. */
        private fun splitAtJoints() {
            val tracks = edges.indices.filter { (edges[it].item as? TrackItem)?.item is TrackSegment }
            val ends = tracks.map { edges[it].a to edges[it].b }
            val tree = BoxTree.of(tracks.map { checkNotNull(edges[it].item).box })
            val pieces = tracks.map { IntList().also { list -> list.add(it) } }
            ends.forEachIndexed { i, (a, b) ->
                for (end in intArrayOf(a, b)) {
                    val near = IntList()
                    tree.forEach(Box.ofCorners(spots[end].at, spots[end].at)) { if (it != i) near.add(it) }
                    for (other in near.toIntArray().sortedArray()) split(end, pieces[other])
                }
            }
        }

        /** How far along the edge [spot] is, from 0 to 1, or 0 where the edge does not touch it. */
        private fun Edge.partAt(spot: Spot): Double {
            if (layer != spot.layer || checkNotNull(item).shape(layer)?.collides(spot.at, 0) != true) return 0.0
            val from = spots[a].at.toReal()
            val way = spots[b].at.toReal() - from
            return (spot.at.toReal() - from).dot(way) / way.dot(way)
        }

        private fun split(end: Int, pieces: IntList) {
            val spot = spots[end]
            for (number in pieces.toIntArray()) {
                val edge = edges[number]
                val t = edge.partAt(spot)
                if (t <= NEAR_END || t >= 1 - NEAR_END) continue
                val from = spots[edge.a].at.toReal()
                val joint = spot((from + (spots[edge.b].at.toReal() - from) * t).rounded(), spot.layer)
                if (joint == edge.a || joint == edge.b) continue
                val b = edge.b
                pieces.add(edges.size)
                add(Edge(joint, b, edge.length * (1 - t), edge.delay * (1 - t), edge.item, edge.layer))
                edgesAt[b] = edgesAt[b].without(number)
                edgesAt[joint].add(number)
                edge.b = joint
                edge.length *= t
                edge.delay *= t
                add(Edge(end, joint, 0.0, 0.0, null, spot.layer))
            }
        }

        private fun IntList.without(value: Int) = IntList().also { list -> toIntArray().forEach { if (it != value) list.add(it) } }

        fun find(items: List<PlacedItem>, first: PadItem, last: PadItem, bridges: List<ChainBridge>, bridgeDelay: Double): ChainRoute {
            add(first)
            add(last)
            for (item in items) {
                when (item) {
                    is TrackItem -> add(item)
                    is ViaItem -> add(item)
                    is PadItem -> add(item)
                    else -> Unit
                }
            }
            for (bridge in bridges) add(bridge, bridgeDelay)
            splitAtJoints()
            for (own in spotsOf.values) for (i in 1 until own.size) add(Edge(own[0], own[i], 0.0, 0.0, null, spots[own[i]].layer))
            val root = spotsOf.getValue(first).firstOrNull()
            val goal = spotsOf.getValue(last).firstOrNull()
            return if (root == null || goal == null) ChainRoute(State.WITHOUT_ENDS) else route(root, goal)
        }

        private fun route(root: Int, goal: Int): ChainRoute {
            val cameBy = IntArray(spots.size) { NOT_SEEN }
            cameBy[root] = START
            val open = IntList().also { it.add(root) }
            var seen = 0
            while (seen < open.size) {
                val spot = open[seen++]
                for (number in edgesAt[spot].toIntArray()) {
                    if (number == cameBy[spot]) continue
                    val next = edges[number].other(spot)
                    if (cameBy[next] != NOT_SEEN) return ChainRoute(State.WITH_LOOPS)
                    cameBy[next] = number
                    open.add(next)
                }
            }
            if (cameBy[goal] == NOT_SEEN) return ChainRoute(State.APART)
            val trunk = LinkedHashSet<Int>()
            val onTrunk = HashSet<Int>().also { it += goal }
            var spot = goal
            while (cameBy[spot] != START) {
                trunk += cameBy[spot]
                spot = edges[cameBy[spot]].other(spot)
                onTrunk += spot
            }
            val stubs = onTrunk.sorted().flatMap { at ->
                edgesAt[at].toIntArray().filter { it !in trunk }.map { stub(at, it) }
            }.filter { it.length > 0 || it.items.isNotEmpty() }
            return ChainRoute(State.WHOLE, trunk.sumOf { edges[it].length }, trunk.sumOf { edges[it].delay }, stubs)
        }

        /** All that is behind the edge [first] at the spot [from]. There are no loops, so that no other branch meets it. */
        private fun stub(from: Int, first: Int): Stub {
            val items = LinkedHashSet<PlacedItem>()
            var length = 0.0
            var delay = 0.0
            val open = ArrayDeque(listOf(from to first))
            while (open.isNotEmpty()) {
                val (at, number) = open.removeFirst()
                val edge = edges[number]
                length += edge.length
                delay += edge.delay
                edge.item?.let(items::add)
                val next = edge.other(at)
                for (other in edgesAt[next].toIntArray()) if (other != number) open += next to other
            }
            return Stub(spots[from].at, edges[first].layer, items.toList(), length, delay)
        }
    }

    companion object {
        /** Nearer to the end of a track than this part of its length counts as its end. */
        private const val NEAR_END = 1e-4
        private const val NOT_SEEN = -2
        private const val START = -1

        /**
         * The way between the pads [first] and [last] over [items], all tracks, vias and pads of a chain of nets. [bridgeDelay] is
         * the delay in attoseconds for each millimetre of a part between two nets.
         */
        fun of(items: List<PlacedItem>, first: Uuid?, last: Uuid?, meter: RouteMeter, bridgeDelay: Double = 0.0): ChainRoute {
            if (items.isEmpty()) return ChainRoute(State.EMPTY)
            val pads = items.filterIsInstance<PadItem>()
            val start = pads.find { it.item.id == first }
            val end = pads.find { it.item.id == last }
            if (start == null || end == null) return ChainRoute(State.WITHOUT_ENDS)
            return Finder(meter, meter::profileOf).find(items, start, end, chainBridges(pads), bridgeDelay)
        }
    }
}
