package dittotrace.autorouting

import dittotrace.board.ItemKey
import dittotrace.board.connectivity.Cluster
import dittotrace.board.connectivity.Gap
import dittotrace.board.connectivity.Node
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.readsPlaces
import dittotrace.board.view.BoardOutline
import dittotrace.geometry.AreaIndex
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.model.Layer
import dittotrace.routing.LayerRange
import dittotrace.routing.RoutedItem
import dittotrace.routing.RoutedSegment
import dittotrace.routing.RoutedVia
import dittotrace.routing.RoutingBench
import dittotrace.routing.ViaForm
import dittotrace.routing.firstObstacle
import dittotrace.work.StopSign
import kotlin.math.sqrt

/**
 * Shows for some joints that no route can close them, whatever way the others take. From the copper at an end it goes to all places
 * that a track or a via can be at beside what stays on the board, and where these come to an end before other copper of the net, there
 * is no way. Each place stands for a small square, and what is tried there is smaller by as much as the square is, so that nothing
 * that fits is missed. It is about tracks and vias through the whole board that are as small as the router makes them. A joint it says
 * nothing about may still be impossible.
 */
internal class Proof(private val scope: Scope, private val state: Standing, private val stop: StopSign) {
    /** The board with nothing but what stays there in any case. */
    private val bare: RuleBook by lazy(LazyThreadSafetyMode.NONE) {
        val facts = state.book.facts
        state.book.after(facts.board.edited { facts.view.forEach { if (scope.isOurs(it)) remove(it.key.handle) } })
    }
    private val connectivity = state.book.facts.connectivity.value
    private val nets = state.gaps.mapTo(LinkedHashSet()) { it.from.node.net }

    // Where rules differ from place to place, what holds for the middle of a square may not hold for all of it.
    private val isPossible = ConstraintKind.entries.none(state.book::readsPlaces)
    private val bench by lazy(LazyThreadSafetyMode.NONE) { RoutingBench(bare) }
    private val sizes by lazy(LazyThreadSafetyMode.NONE) { SizeClasses(bench, bare.facts, nets.toList()) }
    private var left = MOST_PROBES

    /** The items of the pieces that were found to have no way out, with the reason. */
    val shut = HashMap<ItemKey, OpenJoint.Reason>()

    /** The items of all pieces that have no copper on the board at all, as nothing may be laid across its edge. */
    fun outside(): Map<ItemKey, OpenJoint.Reason> = buildMap {
        val outline = BoardOutline.of(state.book.facts.board).takeIf { it.isWhole && it.area.isNotEmpty() }?.let { AreaIndex(it.area) }
        for (cluster in nets.flatMap { connectivity.wiring(it).clusters }) {
            val isOnBoard = outline == null || cluster.nodes.any { node ->
                val item = state.book.facts.view[node.key]
                // Areas are cut off at the edge.
                node is Node.Island || item == null || node.layers.any { layer -> item.shape(layer)?.let(outline::meets) == true }
            }
            if (!isOnBoard) put(cluster, OpenJoint.Reason.OUT_OF_BOARD)
        }
    }

    private fun MutableMap<ItemKey, OpenJoint.Reason>.put(cluster: Cluster, reason: OpenJoint.Reason) {
        for (node in cluster.nodes) {
            val item = state.book.facts.view[node.key]
            // Areas of copper can be in several pieces at once, and what is laid here may go again.
            if (node !is Node.Island && item != null && !scope.isOurs(item)) put(node.key, reason)
        }
    }

    fun isImpossible(gap: Gap): Boolean {
        if (!isPossible) return false
        val clusters = connectivity.wiring(gap.from.node.net).clusters
        val ends = listOf(gap.from.node, gap.to.node).map { node -> clusters.first { node in it.nodes } }
        val end = ends.firstOrNull { isShutIn(it, clusters) }
        if (end != null) shut.put(end, OpenJoint.Reason.IMPOSSIBLE)
        return end != null
    }

    /** Whether there is no way from [cluster] to any other of [clusters]. */
    private fun isShutIn(cluster: Cluster, clusters: List<Cluster>): Boolean {
        val view = bare.facts.view
        val own = cluster.nodes.filter { view[it.key] != null }
        val others = clusters.filter { it !== cluster }.flatMap { it.nodes }.filter { view[it.key] != null && it !is Node.Island }
        // Zones are filled anew around new tracks, so all of their area may come to be joined.
        val net = cluster.nodes.first().net
        val zones = bare.facts.zones.filter { it.net == net && it.item.rule == null }.map { it.box }
        // Large squares are quicker, but miss some narrow walls.
        return own.isNotEmpty() && FINENESS.any { Flood(net, it, others, zones).isShutIn(own) }
    }

    private inner class Flood(net: Int, fineness: Int, private val others: List<Node>, private val zones: List<Box>) {
        private val narrowest = sizes.of.getValue(net).let { it.narrow ?: it }
        private val pitch = narrowest.widths.min() / fineness

        /** How far any point of a square is from its middle, at most. */
        private val slack = (pitch / sqrt(2.0)).toInt() + 1
        private val layers = narrowest.widths.size
        private val near = maxOf(narrowest.via.diameters.first(), narrowest.widest) / 2 + slack
        private val tracks = List(layers) { layer ->
            { at: Point -> RoutedSegment(Segment(at, at), narrowest.widths[layer] - 2 * slack, LayerRange.of(layer), net) }
        }
        private val form = narrowest.via.let { ViaForm(it, slack) }
        private val via = { at: Point -> RoutedVia(at, form, net) }
        private val seen = HashSet<Square>()
        private val next = ArrayDeque<Square>()
        private val tried = HashSet<Point>()
        private val end = maxOf(left - MOST_FOR_ONE, 0)

        fun isShutIn(own: List<Node>): Boolean {
            var isShut = own.all(::start)
            while (isShut && next.isNotEmpty()) isShut = goOn(next.removeFirst()) && left > end && !stop.isUp()
            return isShut
        }

        /** Goes on from a [square] to those around it, unless other copper of the net is in reach, in which case it says no. */
        private fun goOn(square: Square): Boolean {
            val (x, y, layer) = square
            val at = Point(x * pitch, y * pitch)
            val hasVia = tried.add(at) && isFree(via(at))
            val hasTrack = isFree(tracks[layer](at))
            val on = if (hasVia) null else bench.rules.numbers.layer(layer)
            if ((hasVia || hasTrack) && isAtOther(at, on)) return false
            if (hasVia) for (other in 0 until layers) reach(Square(x, y, other))
            if (hasTrack) for (dy in -1..1) for (dx in -1..1) reach(Square(x + dx, y + dy, layer))
            return true
        }

        /** Whether something at [at], on [layer] or on all where that is null, can touch other copper of the net. */
        private fun isAtOther(at: Point, layer: Layer?): Boolean =
            others.any { (layer == null || layer in it.layers) && it.covers(at, near) } || zones.any { it.inflated(near).contains(at) }

        /** Notes the squares from which a track or via can touch [node]. Says no where there are too many. */
        private fun start(node: Node): Boolean {
            val box = node.box.inflated(near)
            val across = (box.left / pitch - 1)..(box.right / pitch + 1)
            val down = (box.top / pitch - 1)..(box.bottom / pitch + 1)
            if (across.count().toLong() * down.count() > MOST_PROBES) return false
            val on = (0 until layers).filter { bench.rules.numbers.layer(it) in node.layers }
            for (y in down) {
                for (x in across) if (node.covers(Point(x * pitch, y * pitch), near)) on.forEach { reach(Square(x, y, it)) }
            }
            return true
        }

        private fun reach(square: Square) {
            if (seen.add(square)) next += square
        }

        private fun isFree(item: RoutedItem): Boolean {
            left--
            return bench.world.firstObstacle(item) == null
        }
    }

    private data class Square(val x: Int, val y: Int, val layer: Int)

    private companion object {
        /** How many squares there are across a track, in one attempt after the other. */
        val FINENESS = listOf(2, 4, 8)

        /** How many places are looked at for all joints together, so that this takes no more than some seconds. */
        const val MOST_PROBES = 1_000_000
        const val MOST_FOR_ONE = 100_000

        /** [form] smaller by [slack] on all sides. */
        fun ViaForm(form: ViaForm, slack: Int): ViaForm =
            form.copy(diameters = form.diameters.map { it - 2 * slack }, drill = maxOf(form.drill - 2 * slack, 1))
    }
}
