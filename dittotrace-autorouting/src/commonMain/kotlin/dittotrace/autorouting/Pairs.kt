package dittotrace.autorouting

import dittotrace.board.BoardLayers
import dittotrace.board.connectivity.Gap
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.isPositive
import dittotrace.board.rules.partner
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.geometry.Point
import dittotrace.geometry.distanceTo
import dittotrace.geometry.rounded
import dittotrace.geometry.toReal
import dittotrace.model.Layer
import dittotrace.routing.RoutedItem
import dittotrace.routing.RoutingBench
import dittotrace.routing.World
import dittotrace.routing.firstObstacle
import dittotrace.work.StopSign
import dittotrace.work.mapInParallel
import dittotrace.work.threadCount
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.fetchAndIncrement
import kotlin.random.Random

/**
 * Lays differential pairs before all else, with their two tracks side by side. That is done where there is a rather straight way between
 * two pairs of pads, with vias at two places of it at most. The nets of other pairs are routed one by one later, like all the rest.
 */
internal class Pairs(private val scope: Scope, private val stop: StopSign, private val random: Random) {
    /** The end of a pair: a pad of the positive net, and where tracks join it. */
    private class End(val pad: PlacedItem, val at: Point)

    /** The layers that a pair goes along, and where it gets from each to the next. */
    private class Way(val layers: List<Int>, val turns: List<Point>)

    private class Errand(val from: End, val to: End, val length: Double)

    /** Lays pairs on a branch of its own, which has what was laid elsewhere too once that was [added]. */
    private inner class Worker(private val book: RuleBook) {
        val bench = RoutingBench(book)
        val world: World = bench.world.branch()
        private val layers = (0 until bench.rules.numbers.count).filter { isOpen(bench.rules.numbers.layer(it), book) }

        /** What the pair of [errand] comes to beside all that is there, or nothing where it finds no way. */
        fun itemsFor(errand: Errand): List<RoutedItem> {
            val old = world.added.toHashSet()
            return laid(errand, bench, layers, world)?.added.orEmpty().filter { it !in old }
        }

        fun add(items: List<RoutedItem>) = items.forEach(world::add)
    }

    /** The rules of [book] with the board with the pairs. */
    @OptIn(ExperimentalAtomicApi::class)
    fun laid(book: RuleBook): RuleBook {
        val errands = scope.nets.filter { book.facts.isPositive(it) }.flatMap { errandsFor(it, book) }.sortedBy { it.length }
        if (errands.isEmpty()) return book
        val workers = mapInParallel(minOf(threadCount, errands.size)) { Worker(book) }
        val first = workers.first()
        for (batch in errands.chunked(BATCH)) {
            if (stop.isUp()) break
            val next = AtomicInt(0)
            val found = mapInParallel(batch.size, { workers[next.fetchAndIncrement()] }) { worker, i -> worker.itemsFor(batch[i]) }
            for ((errand, items) in batch.zip(found)) {
                // Those of a batch do not know of each other, so one that is in the way of an earlier one is laid again.
                val isFree = items.all { first.world.firstObstacle(it) == null }
                val news = if (isFree) items else first.itemsFor(errand)
                workers.forEach { it.add(news) }
            }
        }
        return if (first.world.added.isEmpty()) book else book.after(first.bench.boardWith(first.world, random))
    }

    private fun isOpen(layer: Layer, book: RuleBook): Boolean =
        scope.options.layers?.contains(layer) ?: (layer !in scope.planes && book.facts.board.layers.use(layer) != BoardLayers.Use.POWER)

    /** What is missing in the net [positive] where the same is missing in its partner. */
    private fun errandsFor(positive: Int, book: RuleBook): List<Errand> {
        val partner = book.facts.partner(positive)?.takeIf { it in scope.nets } ?: return emptyList()
        val connectivity = book.facts.connectivity.value
        val others = connectivity.wiring(partner).gaps
        return connectivity.wiring(positive).gaps.mapNotNull { gap ->
            val from = book.facts.view[gap.from.node.key] as? PadItem
            val to = book.facts.view[gap.to.node.key] as? PadItem
            val isMatched = others.any { it.isBeside(gap) }
            if (from == null || to == null || !isMatched) null else Errand(End(from, gap.from.at), End(to, gap.to.at), gap.length)
        }
    }

    /** Whether both ends of this are near those of [other], for the way between them. */
    private fun Gap.isBeside(other: Gap): Boolean {
        val most = other.length * MOST_APART
        fun areNear(a: Point, b: Point) = a.distanceTo(other.from.at) <= most && b.distanceTo(other.to.at) <= most
        return areNear(from.at, to.at) || areNear(to.at, from.at)
    }

    private fun laid(errand: Errand, bench: RoutingBench, layers: List<Int>, world: World): World? {
        val numbers = bench.rules.numbers
        fun End.isOn(number: Int) = numbers.layer(number) in pad.layers
        val ways = layers.map { Way(listOf(it), emptyList()) } +
            if (scope.options.mostVias == null) waysThrough(errand, layers) else emptyList()
        val possible = ways.filter { errand.from.isOn(it.layers.first()) && errand.to.isOn(it.layers.last()) }.take(MOST_WAYS)
        return possible.firstNotNullOfOrNull { way ->
            bench.withPair(
                world,
                way.layers,
                way.turns,
                errand.from.pad to errand.from.at,
                errand.to.pad to errand.to.at,
            )?.takeIf(::isInside)
        }
    }

    /** Ways with vias near the start alone, near the end alone, and near both. */
    private fun waysThrough(errand: Errand, layers: List<Int>): List<Way> {
        val from = errand.from.at
        val to = errand.to.at
        fun between(share: Double) = from + ((to - from).toReal() * share).rounded()
        val spots = OFFSETS.map { minOf(it / errand.length, MOST_OFFSET) }.distinct()
        return buildList {
            for (first in layers) {
                for (second in layers) {
                    if (second != first) {
                        for (spot in spots) {
                            add(Way(listOf(first, second), listOf(between(spot))))
                            add(Way(listOf(first, second), listOf(between(1 - spot))))
                            add(Way(listOf(first, second, first), listOf(between(spot), between(1 - spot))))
                        }
                    }
                }
            }
        }
    }

    private fun isInside(world: World): Boolean {
        val area = scope.options.area ?: return true
        return world.added.all { item -> item.shape(item.layers.start)?.let { it.box in area } != false }
    }

    private companion object {
        /** How far apart the two lines of a pair may end, as a share of their length. */
        const val MOST_APART = 0.5

        /** How many pairs are laid at the same time, whatever number of threads there is. */
        const val BATCH = 16

        /** How many ways are tried for each pair. */
        const val MOST_WAYS = 8

        /** How far from the ends vias are tried, in nanometres, and at most as a share of the whole way. */
        val OFFSETS = listOf(1_500_000.0, 3_000_000.0)
        const val MOST_OFFSET = 0.4
    }
}
