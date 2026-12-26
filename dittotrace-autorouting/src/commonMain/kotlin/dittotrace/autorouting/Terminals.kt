package dittotrace.autorouting

import dittotrace.board.ItemKey
import dittotrace.board.connectivity.Gap
import dittotrace.board.connectivity.NetWiring
import dittotrace.board.connectivity.Node
import dittotrace.board.ring
import dittotrace.board.shape
import dittotrace.drawing.shapes
import dittotrace.geometry.CompoundShape
import dittotrace.geometry.Direction
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Shape
import dittotrace.geometry.add
import dittotrace.geometry.cornerTrace
import dittotrace.model.Layer
import dittotrace.routing.LayerRange
import dittotrace.routing.Line
import dittotrace.routing.RoutingBench
import dittotrace.routing.firstObstacle
import kotlin.math.roundToInt

/** Finds where tracks can start and end on the copper that a net has already. */
internal class Terminals(private val bench: RoutingBench, private val ground: Ground, private val starved: Map<ItemKey, Layer>) {
    private val lattice = ground.lattice
    private val painter = Painter(lattice)

    /** The net [wiring] is of, or null where nothing of it can be routed. */
    fun plan(wiring: NetWiring, number: Int, sizes: SizeClass): NetPlan? {
        val box = lattice.box
        val gaps = wiring.gaps.filter { it.from.at in box && it.to.at in box }
        val clusters = wiring.clusters
        val numbers = HashMap<Node, Int>()
        clusters.forEachIndexed { i, cluster -> for (node in cluster.nodes) numbers[node] = i }
        val missing = gaps.sortedBy(Gap::length).mapTo(ArrayList()) { gap ->
            Missing(numbers.getValue(gap.from.node), numbers.getValue(gap.to.node), between(gap.from.at, gap.to.at))
        }
        val parts = clusters.mapTo(ArrayList()) { part(it.nodes, number, sizes) }
        val spokes = clusters.flatMap { it.nodes }.flatMap(::spokesOf)
        for ((pad, island) in spokes) {
            val from = pad.pad.at
            missing += Missing(parts.size, parts.size + 1, between(from, from))
            parts += part(listOf(pad), number, sizes)
            parts += part(listOf(island), number, sizes)
        }
        return if (missing.isEmpty()) null else NetPlan(wiring.net, number, sizes, parts, missing)
    }

    /** The islands that [node] needs a track into, each with the pad that it is. */
    private fun spokesOf(node: Node): List<Pair<Node.PadNode, Node.Island>> {
        val layer = starved[node.key]
        if (layer == null || node !is Node.PadNode || node.pad.at !in lattice.box) return emptyList()
        val around = bench.rules.book.facts.connectivity.value.neighbours(node)
        return around.filterIsInstance<Node.Island>().filter { it.layer == layer }.map { node to it }
    }

    private fun between(a: Point, b: Point): Window {
        val x = listOf(a.x, b.x).map { ((it - lattice.origin.x) / lattice.pitch).coerceIn(0, lattice.width - 1) }
        val y = listOf(a.y, b.y).map { ((it - lattice.origin.y) / lattice.pitch).coerceIn(0, lattice.height - 1) }
        return Window(x.min(), y.min(), x.max(), y.max())
    }

    private fun part(nodes: List<Node>, number: Int, sizes: SizeClass): Part {
        val places = List(lattice.layers) { Runs() }
        val narrow = List(lattice.layers) { Runs() }
        val leads = HashMap<Int, Polyline>()
        for (node in nodes) {
            for (layer in 0 until lattice.layers) {
                val on = bench.rules.numbers.layer(layer)
                if (on !in node.layers) continue
                if (node is Node.PadNode && isSmall(node, on)) {
                    val isFound = lead(node, layer, number, sizes, places[layer], leads)
                    if (!isFound && sizes.narrow != null) lead(node, layer, number, sizes.narrow!!, narrow[layer], leads)
                } else {
                    paint(node, on, places[layer])
                }
            }
        }
        if (narrow.all { it.isEmpty }) return Part(places, null, leads)
        for (layer in 0 until lattice.layers) places[layer].forEach { y, from, to -> narrow[layer].add(y, from, to) }
        return Part(places, narrow, leads)
    }

    private fun isSmall(node: Node.PadNode, layer: Layer): Boolean = node.pad.size(layer).let { minOf(it.x, it.y) } < SMALL * lattice.pitch

    /** Finds the nearest place each way from the middle of the pad [node] that a track can go to, straight for as long as it can. */
    private fun lead(
        node: Node.PadNode,
        layer: Int,
        number: Int,
        sizes: SizeClass,
        places: Runs,
        leads: MutableMap<Int, Polyline>,
    ): Boolean {
        val on = bench.rules.numbers.layer(layer)
        val from = node.pad.center(on)
        val steps = (node.pad.size(on).let { maxOf(it.x, it.y) } / 2 + FARTHEST) / lattice.pitch + FARTHEST_STEPS
        val map = ground.tracks[sizes.number][layer]
        fun isFree(way: Polyline) = bench.world.firstObstacle(Line(way, sizes.widths[layer], LayerRange.of(layer), node.net)) == null
        var isFound = false
        for (direction in Direction.entries) {
            for (step in 0..steps) {
                val ahead = from + direction.step * (step * lattice.pitch)
                val x = ((ahead.x - lattice.origin.x).toDouble() / lattice.pitch).roundToInt()
                val y = ((ahead.y - lattice.origin.y).toDouble() / lattice.pitch).roundToInt()
                if (!lattice.whole.contains(x, y)) break
                val at = lattice.index(x, y)
                val owner = map[at]
                if (owner == Ground.FREE || owner.toInt() == number) {
                    val way = cornerTrace(from, lattice.at(at), startsDiagonal = direction.isDiagonal)
                    if (way.segmentCount == 0 || isFree(way)) {
                        val place = layer * lattice.size + at
                        if (leads.put(place, way) == null) places.add(y, x, x)
                        isFound = true
                        break
                    }
                }
                if (step > 0 && !isFree(polylineOf(from, ahead))) break
            }
        }
        return isFound
    }

    private fun paint(node: Node, layer: Layer, places: Runs) {
        // Tracks are thin, so the nearest places count though they are beside them.
        val near = lattice.pitch * NEAR
        fun draw(shape: Shape, reach: Double) = painter.paint(shape, reach, isForTracks = false, places)
        when (node) {
            is Node.Island -> for (polygon in node.area.polygons) painter.inside(polygon.contours, places)
            is Node.PadNode -> draw(node.pad.shape(layer), 0.0)
            is Node.ViaNode -> draw(node.via.ring(layer), 0.0)
            is Node.TrackNode -> draw(node.track.shape(), maxOf(0.0, near - node.track.width / 2.0))
            is Node.ShapeNode -> draw(CompoundShape(node.shape.graphic.shapes(CURVE_ERROR)), 0.0)
        }
    }

    private companion object {
        const val NEAR = 0.75
        const val CURVE_ERROR = 5_000

        /** Pads that are narrower than so many places are too small to start anywhere on them. */
        const val SMALL = 6

        /** How far beyond a pad tracks start at most, in nanometres and places. */
        const val FARTHEST = 300_000
        const val FARTHEST_STEPS = 3
    }
}

private fun polylineOf(a: Point, b: Point): Polyline = Polyline().also {
    it.add(a)
    it.add(b)
}
