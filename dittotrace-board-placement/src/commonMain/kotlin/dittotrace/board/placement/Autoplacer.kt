package dittotrace.board.placement

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.Nets
import dittotrace.board.connectivity.Connectivity
import dittotrace.board.isHeld
import dittotrace.board.moved
import dittotrace.board.rules.Judge
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.BoardOutline
import dittotrace.board.view.BoardView
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.geometry.AreaIndex
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.maths.hypot
import dittotrace.model.Layer
import dittotrace.model.Uuid
import dittotrace.work.Progress
import dittotrace.work.Stages
import dittotrace.work.StopSign
import dittotrace.work.mapInParallel
import kotlin.math.abs

/** A [board] with footprints in new places, and the ids of those that found none and stay where they were. */
class Placement(val board: Board, val unplaced: List<Uuid>)

/**
 * Finds places on the board of [book] for footprints, one after another: first for those that are large and have many connections.
 * Each goes where its connections to pads on the board are shortest, and those upright or level count as shorter than slanted ones.
 * Places are tried [step] apart. Which way a footprint is turned, and which side it is on, stays as it is.
 */
class Autoplacer(
    private val book: RuleBook,
    step: Int = 1_000_000,
    private val stop: StopSign = StopSign.NEVER,
    private val progress: Progress = Progress.NONE,
) {
    private val step = maxOf(step, LEAST_STEP)
    private val board = book.facts.board
    private val outline: AreaIndex? = BoardOutline.of(board).takeIf { it.isWhole && it.area.isNotEmpty() }?.let { AreaIndex(it.area) }

    /** The footprints that are not on the board. */
    fun outside(): List<Uuid> =
        board.items.items.filterIsInstance<Footprint>().filter { outline?.contains(it.at) != true }.map { it.id }.toList()

    /** The board with places found for the footprints of [ids]. Locked ones stay, and so do all where the board has no whole edge. */
    fun placed(ids: Collection<Uuid>): Placement {
        val waiting = ids.mapNotNull { board.handles[it] }.filter { board.items[it] is Footprint && !board.isHeld(it) }.distinct().sorted()
        if (outline == null) return Placement(board, waiting.map { board.items[it].id })
        return Run(outline, waiting).placed()
    }

    private inner class Run(outline: AreaIndex, private val waiting: List<Int>) {
        private val area = outline.box
        private val front = PlacingGrid(area, step)
        private val back = PlacingGrid(area, step)
        private var view: BoardView = book.facts.view
        private val judge = Judge(book)

        init {
            front.free(outline)
            view.forEach { drawn ->
                if (drawn.parent == null && drawn.item is BoardShape && Layer.EDGE_CUTS !in drawn.layers) {
                    drawn.layers.firstOrNull()?.let(drawn::shape)?.let { front.take(it, step) }
                }
            }
            back.copyFrom(front)
            val open = waiting.toHashSet()
            forEachFootprint { if (it.key.handle !in open) settle(it) }
        }

        private fun forEachFootprint(action: (FootprintItem) -> Unit) = view.forEach { if (it is FootprintItem) action(it) }

        private fun item(handle: Int) = view[ItemKey(handle)] as FootprintItem

        private fun side(layer: Layer) = if (layer == Layer.BACK_COPPER) back else front

        private fun other(layer: Layer) = if (layer == Layer.BACK_COPPER) Layer.FRONT_COPPER else Layer.BACK_COPPER

        /** How far from a footprint others had better stay, for its tracks. */
        private fun marginOf(item: FootprintItem) = step * item.pads.size / PADS_IN_STEP

        fun placed(): Placement {
            val stages = Stages(progress, listOf(1)).also { it.begin(0, waiting.size) }
            val unplaced = ArrayList<Uuid>()
            val queue = Queue(waiting)
            while (true) {
                val handle = queue.next() ?: break
                val item = item(handle)
                val place = bestPlace(item)
                if (place == null) {
                    unplaced += item.item.id
                } else {
                    view = view.of(view.board.edited { set(handle, item.item.moved(place - item.item.at)) })
                    settle(item(handle))
                    queue.update(view.board, handle)
                }
                stages.step()
            }
            stages.end()
            return Placement(view.board, unplaced)
        }

        /** Takes the room of [item], which stays where it is. */
        private fun settle(item: FootprintItem) {
            val side = side(item.item.layer)
            val room = item.form.boxWithoutTexts.inflated(step / 2)
            if (room.intersects(area)) {
                side.take(room)
                side.keepOff(room, marginOf(item))
            }
            for (pad in item.pads) {
                if (!pad.box.inflated(step).intersects(area)) continue
                val margin = step / 2 + judge.ownClearance(pad, item.item.layer)
                for (layer in COPPER_SIDES) if (layer in pad.layers) side(layer).take(pad.shape(layer), margin)
            }
        }

        private fun bestPlace(item: FootprintItem): Point? {
            val at = item.item.at
            val box = item.form.boxWithoutTexts.moved(-at)
            val grid = side(item.item.layer)
            val first = grid.origin - box.origin
            val from = Point(first.x / step * step, first.y / step * step)
            val end = area.end - box.end
            val search = Search(item, box)
            val columns = steps(from.x, end.x).let { count ->
                mapInParallel(count) { column ->
                    stop.check()
                    search.best(from.x + column * step, from.y, steps(from.y, end.y))
                }
            }
            return columns.reduceOrNull { best, next -> if (next.cost <= best.cost) next else best }?.takeIf { it.cost < NO_COST }?.at
        }

        private fun steps(from: Int, until: Int): Int = if (until <= from) 0 else (until - from - 1) / step + 1

        /** Looks for a place for [item], which takes up [box] around it. */
        private inner class Search(private val item: FootprintItem, private val box: Box) {
            private val margin = marginOf(item)
            private val near = side(item.item.layer)
            private val far = side(other(item.item.layer)).takeIf { item.pads.any { pad -> other(item.item.layer) in pad.layers } }
            private val pads: List<Pair<Point, NetPads>> = netPads()

            /** The pads that are to be joined, by where they are from the footprint, and what they can be joined to. */
            private fun netPads(): List<Pair<Point, NetPads>> {
                val nets = item.pads.map(PadItem::net).filterTo(HashSet()) { it != Nets.NONE }
                val places = HashMap<Int, MutableList<Point>>()
                forEachFootprint { other ->
                    if (other !== item && other.item.at in area) {
                        for (pad in other.pads) if (pad.net in nets) places.getOrPut(pad.net) { ArrayList() } += pad.placed.at
                    }
                }
                val found = places.mapValues { NetPads(it.value) }
                return item.pads.mapNotNull { pad -> found[pad.net]?.let { pad.placed.at - item.item.at to it } }
            }

            /** The best of [count] places from ([x], [top]) down; of those as good, the last. */
            fun best(x: Int, top: Int, count: Int): Place {
                var best = Place(Point.ZERO, NO_COST)
                for (row in 0..<count) {
                    val at = Point(x, top + row * step)
                    val here = box.moved(at)
                    val room = here.inflated(step / 2)
                    if (!near.hasRoom(room) || far?.hasRoom(room) == false) continue
                    val cost = near.cost(here.inflated(margin)) + costOfConnections(at)
                    if (cost <= best.cost) best = Place(at, cost)
                }
                return best
            }

            private fun costOfConnections(at: Point): Double = pads.sumOf { (offset, others) ->
                val pad = at + offset
                val way = checkNotNull(others.nearest(pad)) - pad
                hypot(maxOf(abs(way.x), abs(way.y)).toDouble(), 2.0 * minOf(abs(way.x), abs(way.y)))
            }
        }
    }

    private class Place(val at: Point, val cost: Double)

    /** The footprints under [waiting], in the order in which they get their places. */
    private inner class Queue(waiting: List<Int>) {
        private val left = waiting.toMutableList()
        private val sizes = waiting.associateWith { handle ->
            (book.facts.view[ItemKey(handle)] as FootprintItem).form.boxWithoutTexts.let { it.width.toDouble() * it.height }
        }

        // Only what the pads are to be joined to counts, and not what tracks and zones join already.
        private var connections = Connectivity.of(
            board.edited { board.items.forEach { handle, item -> if (item !is Footprint) remove(handle) } },
        )

        fun update(board: Board, handle: Int) {
            connections = connections.after(connections.board.edited { set(handle, board.items[handle]) })
        }

        /** The one that is the largest for its area and connections. Those without connections come last, the simplest first. */
        fun next(): Int? {
            if (left.isEmpty()) return null
            val counts = counts()
            fun size(handle: Int) = sizes.getValue(handle)
            val joined = left.filter { counts.getValue(it) > 0 }
            val best = if (joined.isEmpty()) {
                left.reversed().minBy { size(it) * padCount(it) }
            } else {
                joined.maxWith(compareBy({ size(it) * counts.getValue(it) }, { size(it) * padCount(it) }, { -it }))
            }
            left -= best
            return best
        }

        private fun padCount(handle: Int) = (board.items[handle] as Footprint).pads.size

        /** How many lines each has that are still to be routed. */
        private fun counts(): Map<Int, Int> {
            val counts = left.associateWithTo(HashMap()) { 0 }
            val nets = left.flatMapTo(HashSet()) { handle -> (board.items[handle] as Footprint).pads.map { it.net } }
            for (gap in nets.flatMap { connections.wiring(it).gaps }) {
                for (end in setOf(gap.from.node.key.handle, gap.to.node.key.handle)) counts[end]?.let { counts[end] = it + 1 }
            }
            return counts
        }
    }

    private companion object {
        const val LEAST_STEP = 250_000

        /** So many pads keep others one step further off. */
        const val PADS_IN_STEP = 16
        const val NO_COST = Double.MAX_VALUE
        val COPPER_SIDES = listOf(Layer.FRONT_COPPER, Layer.BACK_COPPER)
    }
}
