package dittotrace.routing

import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.routing.ComfortPass.Node
import dittotrace.routing.ComfortPass.Shift
import dittotrace.routing.ComfortPass.Trace
import dittotrace.work.StopSign

/**
 * Moves tracks that lie side by side all at once, where none of them could be moved alone as the next one is in its way: a piece of one goes
 * aside, those in its way go aside as far, and so on. That takes out the bends that a whole bundle makes.
 */
internal class BundleMoves(
    private val world: World,
    private val pass: ComfortPass,
    private val traces: List<Trace>,
    nodes: Collection<Node>,
    private val stop: StopSign,
) {
    private val owners = HashMap<RoutedItem, Trace>().also { map -> for (trace in traces) for (item in trace.items) map[item] = trace }
    private val ofVia = nodes.filter { it.canMove && it.via != null }.associateByTo(HashMap()) { checkNotNull(it.via) }

    fun run(): Boolean {
        var isAny = false
        for (trace in traces) {
            var i = 0
            while (i < trace.points.lastIndex) {
                if (stop.isUp()) return isAny
                if (isMoved(trace, i)) isAny = true else i++
            }
        }
        return isAny
    }

    /** Moves the piece of [trace] after the point [i] as far as it takes for one beside it to vanish, if that is any better. */
    private fun isMoved(trace: Trace, i: Int): Boolean {
        val piece = Segment(trace.points[i], trace.points[i + 1])
        val way = ComfortPass.directionOf(piece.a, piece.b) ?: return false
        if (piece in trace.pinned) return false
        return listOf(way.perpendicular, way.perpendicular * -1).any { side ->
            pass.vanishing(trace, i, side, FARTHEST).any { by -> by > 0 && Move(side, by).isDone(trace, i) }
        }
    }

    /** Where a track goes, and its pieces. */
    private class State(val points: List<Point>, val items: List<RoutedSegment>)

    /** One move of several tracks to the same side, [by] so many steps. */
    private inner class Move(private val aside: Point, private val by: Int) {
        /** What each track that has moved was like before. */
        private val before = LinkedHashMap<Trace, State>()

        /** The same for vias. */
        private val vias = LinkedHashMap<Node, RoutedVia>()

        fun isDone(first: Trace, i: Int): Boolean {
            if (!isShifted(first, i)) {
                takeOver(before, vias)
                return false
            }
            val after = before.keys.associateWith { State(it.points, it.items) }
            val viasAfter = vias.mapValues { (node, _) -> checkNotNull(node.via) }
            val all = before.keys + mates(after)
            val now = priceOf(all)
            takeOver(before, vias)
            if (now >= priceOf(all) - ComfortPass.LEAST_GAIN) return false
            takeOver(after, viasAfter)
            settle()
            return true
        }

        private fun priceOf(all: Set<Trace>): Double {
            pass.known.clear()
            val ofVias = vias.keys.sumOf { node -> pass.comfort.priceOf(checkNotNull(node.via)).takeIf { it != Comfort.NEVER } ?: 0.0 }
            return ofVias + all.sumOf { pass.priceOf(it, it.points, null, null) }.also { pass.known.clear() }
        }

        /** The tracks that stay but may have one that moves beside them, before or [after]. */
        private fun mates(after: Map<Trace, State>): Set<Trace> {
            val moved = after.flatMap { (trace, now) ->
                val was = before.getValue(trace).items
                now.items.filter { it !in was } + was.filter { it !in now.items }
            }
            return moved.flatMapTo(LinkedHashSet()) { item ->
                val found = ArrayList<Trace>()
                world.near(world.boxOf(item).inflated(ComfortPass.FARTHEST), item.layers) { other ->
                    owners[other]?.let(found::add)
                    true
                }
                found
            }
        }

        /** How [piece] goes along with the others, or null where they go the way that it lies. */
        private fun shiftOf(piece: Segment): Shift? {
            val way = ComfortPass.directionOf(piece.a, piece.b) ?: return null
            val side = way.perpendicular.let { if (it.dot(aside) < 0) it * -1 else it }
            val length = ComfortPass.stepsOf(piece.a, piece.b)
            return if (side.dot(aside) == 0L) null else Shift(way, side, by, 0, length, length)
        }

        /** Moves the piece of [trace] after the point [i], and all that is in its way then. */
        private fun isShifted(trace: Trace, i: Int): Boolean {
            val points = trace.points
            val shift = if (before.size < MOST_TRACES) shiftOf(Segment(points[i], points[i + 1])) else null
            val (from, to, news) = shift?.takeIf { Segment(points[i], points[i + 1]) !in trace.pinned }?.let { pass.shifted(trace, i, it) }
                ?: return false
            val added = put(trace, ComfortPass.tidied(points.subList(0, from) + news + points.subList(to + 1, points.size)))
            return added.all { item -> pass.isInside(item.segment.a) && pass.isInside(item.segment.b) && isCleared(item) }
        }

        /** Has all make way for [item]. */
        private fun isCleared(item: RoutedItem): Boolean {
            var left = MOST_PIECES
            while (left-- > 0) {
                val hit = world.firstObstacle(item)?.item ?: return true
                val trace = owners[hit]
                val node = ofVia[(hit as? Hole)?.owner ?: hit]
                val isAway = when {
                    trace != null -> trace !in before && isShifted(trace, leftBehind(trace, trace.items.indexOf(hit), item))
                    node != null -> node !in vias && isMoved(node)
                    else -> false
                }
                if (!isAway) return false
            }
            return false
        }

        /**
         * The piece of [trace] to move so that it makes way for [item], where the piece [i] is in its way. That can be a slope, and then the
         * straight piece next to it that [item] has gone past is to go along, not the slope.
         */
        private fun leftBehind(trace: Trace, i: Int, item: RoutedItem): Int {
            val at = (item as? RoutedSegment)?.segment?.a ?: return i
            fun isAcross(k: Int) = trace.items[k].segment.let { (it.b - it.a).dot(aside) == 0L }
            if (isAcross(i)) return i
            return listOf(i + 1, i - 1).firstOrNull { k ->
                k in trace.items.indices && isAcross(k) &&
                    (trace.items[k].segment.a - at).dot(aside) < 0
            }
                ?: i
        }

        /** Moves the via of [node] with the ends of its tracks, and all that is in its way then. */
        private fun isMoved(node: Node): Boolean {
            val old = checkNotNull(node.via)
            val new = old.with(at = node.at + aside * by, parent = null)
            val isFixed = node.traces.any { it in before || it.ends[0] === it.ends[1] || it.pinned.isNotEmpty() }
            if (isFixed || !pass.isInside(new.at) || pass.isNearOwnPad(new, old)) return false
            pass.known.clear()
            val ways = node.traces.map { trace -> pass.wayTo(trace, node, new.at)?.first ?: return false }
            vias[node] = old
            put(node, new)
            val added = node.traces.flatMapIndexed { i, trace -> put(trace, ways[i]) }
            return isCleared(new) && added.all(::isCleared)
        }

        private fun put(node: Node, via: RoutedVia) {
            world.remove(checkNotNull(node.via))
            world.add(via)
            node.via = via
            node.at = via.at
        }

        /** Puts [trace] on its new way over [points], and gives what is new of it. */
        private fun put(trace: Trace, points: List<Point>): List<RoutedSegment> {
            before[trace] = State(trace.points, trace.items)
            val known = trace.items.associateByTo(HashMap()) { it.segment }
            val added = ArrayList<RoutedSegment>()
            val line = trace.line
            val items = points.zipWithNext { a, b ->
                known.remove(Segment(a, b)) ?: RoutedSegment(Segment(a, b), line.width, line.layers, line.net).also(added::add)
            }
            known.values.forEach(world::remove)
            added.forEach(world::add)
            trace.points = points
            trace.items = items
            return added
        }

        /** Has the tracks and [vias] be as these say. */
        private fun takeOver(states: Map<Trace, State>, vias: Map<Node, RoutedVia>) {
            for ((node, via) in vias) put(node, via)
            for ((trace, state) in states) (trace.items - state.items.toSet()).forEach(world::remove)
            for ((trace, state) in states) {
                (state.items - trace.items.toSet()).forEach(world::add)
                trace.points = state.points
                trace.items = state.items
            }
        }

        private fun settle() {
            for ((node, was) in vias) {
                ofVia.remove(was)
                ofVia[checkNotNull(node.via)] = node
            }
            for ((trace, was) in before) {
                val box = trace.box
                was.items.forEach(owners::remove)
                trace.items.forEach { owners[it] = trace }
                pass.unsettle(was.items.fold(box) { all, item -> all.merged(item.shape(0).box) }.inflated(ComfortPass.FARTHEST))
            }
        }
    }

    private companion object {
        /** The largest bend that is taken out, in nanometres. */
        const val FARTHEST = 4_000_000
        const val MOST_TRACES = 16
        const val MOST_PIECES = 6
    }
}
