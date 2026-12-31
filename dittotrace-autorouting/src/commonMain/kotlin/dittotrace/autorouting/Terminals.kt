package dittotrace.autorouting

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
import dittotrace.routing.RoutedSegment
import dittotrace.routing.RoutingBench
import dittotrace.routing.findObstacles
import dittotrace.routing.firstObstacle
import kotlin.math.roundToInt

/** Finds where tracks can start and end on the copper that a net has already. */
internal class Terminals(private val bench: RoutingBench, private val ground: Ground, private val task: Task) {
    private val lattice = ground.lattice
    private val painter = Painter(lattice)

    /** The net [wiring] is of, or null where nothing of it can be routed. */
    fun plan(wiring: NetWiring, number: Int, sizes: SizeClass): NetPlan? {
        val box = lattice.box
        val gaps = task.gapsOf(wiring).filter { it.from.at in box && it.to.at in box }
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
        val layer = task.starved[node.key]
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
        val draft = Draft(number, sizes)
        for (node in nodes) {
            for (layer in 0 until lattice.layers) if (bench.rules.numbers.layer(layer) in node.layers) draft.add(node, layer)
        }
        return draft.part(isHint = nodes.singleOrNull() is Node.ViaNode)
    }

    /** A part of the net that maps call [number], as far as it is known. */
    private inner class Draft(private val number: Int, private val sizes: SizeClass) {
        private val places = List(lattice.layers) { Runs() }
        private val narrow = List(lattice.layers) { Runs() }
        private val leads = HashMap<Int, Polyline>()

        fun add(node: Node, layer: Int) {
            val on = bench.rules.numbers.layer(layer)
            if (node !is Node.PadNode || !isSmall(node, on)) return paint(node, on, places[layer])
            val isFound = Leads(node, layer, number, sizes).addTo(places[layer], leads)
            if (!isFound) sizes.narrow?.let { Leads(node, layer, number, it).addTo(narrow[layer], leads) }
        }

        fun part(isHint: Boolean): Part {
            if (narrow.all { it.isEmpty }) return Part(places, null, leads, isHint)
            for (layer in 0 until lattice.layers) places[layer].forEach { y, from, to -> narrow[layer].add(y, from, to) }
            return Part(places, narrow, leads)
        }
    }

    private fun isSmall(node: Node.PadNode, layer: Layer): Boolean = node.pad.size(layer).let { minOf(it.x, it.y) } < SMALL * lattice.pitch

    /** The ways out of the small pad [node] on [layer], for tracks of [sizes] of the net that maps call [number]. */
    private inner class Leads(private val node: Node.PadNode, private val layer: Int, private val number: Int, sizes: SizeClass) {
        private val on = bench.rules.numbers.layer(layer)
        private val from = node.pad.center(on)
        private val steps = (node.pad.size(on).let { maxOf(it.x, it.y) } / 2 + FARTHEST) / lattice.pitch + FARTHEST_STEPS
        private val map = ground.tracks[sizes.number][layer]
        private val width = sizes.widths[layer]

        /**
         * Finds the nearest place each way from the middle of the pad that a track can go to, straight for as long as it can. Adds those to
         * [places] and the ways there to [leads], and says whether there are any.
         */
        fun addTo(places: Runs, leads: MutableMap<Int, Polyline>): Boolean {
            val found = Direction.entries.mapNotNull(::nearest)
            for ((at, way) in found) {
                if (leads.put(layer * lattice.size + at, way) == null) (at % lattice.width).let { places.add(at / lattice.width, it, it) }
            }
            return found.isNotEmpty()
        }

        private fun nearest(direction: Direction): Pair<Int, Polyline>? {
            for (step in 0..steps) {
                val ahead = from + direction.step * (step * lattice.pitch)
                val at = placeAt(ahead) ?: return null
                val way = if (isOpen(at)) cornerTrace(from, lattice.at(at), startsDiagonal = direction.isDiagonal) else null
                if (way != null && (way.segmentCount == 0 || isFree(way))) return at to way
                if (step > 0 && !isFree(polylineOf(from, ahead))) return null
            }
            return null
        }

        private fun placeAt(p: Point): Int? {
            val x = ((p.x - lattice.origin.x).toDouble() / lattice.pitch).roundToInt()
            val y = ((p.y - lattice.origin.y).toDouble() / lattice.pitch).roundToInt()
            return if (lattice.whole.contains(x, y)) lattice.index(x, y) else null
        }

        private fun isOpen(at: Int): Boolean = map[at].let { it == Ground.FREE || it.toInt() == number }

        /** Whether nothing is in the way of a track there, or only what can be pushed out. */
        private fun isFree(way: Polyline): Boolean {
            val line = Line(way, width, LayerRange.of(layer), node.net)
            val force = task.force ?: return bench.world.firstObstacle(line) == null
            return (0 until way.segmentCount).all { i ->
                bench.world.findObstacles(RoutedSegment.of(line, way.segment(i))).all { force.yielding(it.item) != null }
            }
        }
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
