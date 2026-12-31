package dittotrace.routing

import dittotrace.board.Board
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.largestClearance
import dittotrace.board.view.PlacedItem
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import kotlin.random.Random

/**
 * The things on the board of [book] for work that lays many tracks by itself: it puts them in a branch of [world], and [boardWith]
 * then gives the board with all of them. One thread uses it at a time.
 */
class RoutingBench(book: RuleBook, area: Box? = null) {
    val rules: BoardRoutingRules = BoardRoutingRules(book, mindsMask = true)
    val world: World = BoardWorld(rules).world(RoutingSettings().cornerMode, area?.inflated(book.largestClearance() + ROOM))

    /** The sizes that the rules want for [net] on [layer]. */
    fun sizes(net: Int, layer: Int): RouteSizes {
        val start = RoutedSegment(Segment(Point.ZERO, Point.ZERO), 0, LayerRange.of(layer), net)
        return SizeFinder(world, rules, SizeChoices(followsTrack = false), start, layer, Point.ZERO).sizes()
    }

    /**
     * [on] with a pair of tracks side by side from the pads [from] to the pads [to], where the first of both is the one the pair is
     * taken by. It starts on the first of [layers], and goes on to the next one at each of [turns] in turn. Null where there is no such
     * way that keeps the rules.
     */
    fun withPair(on: World, layers: List<Int>, turns: List<Point>, from: Pair<PlacedItem, Point>, to: Pair<PlacedItem, Point>): World? {
        val start = on.itemOn(layers.first(), from.first)
        val end = on.itemOn(layers.last(), to.first)
        if (start == null || end == null) return null
        val sizes = sizes(start.net, layers.first())
        val placer = PairPlacer(on, RoutingSettings(walkaroundSteps = PAIR_STEPS), sizes)
        placer.switchLayer(layers.first())
        val isDone = sizes.pairGap >= sizes.leastClearance && placer.start(from.second, start) &&
            turns.withIndex().all { (i, turn) -> placer.turn(turn, layers[i + 1], start.net) } &&
            placer.move(to.second, end) && placer.fix(to.second, end)
        return if (isDone) placer.result()?.takeIf { it.isSoundAfter(on) } else null
    }

    /** Takes the pair of [net] to vias at [at], and on to [layer]. Says whether that can be done. */
    private fun PairPlacer.turn(at: Point, layer: Int, net: Int): Boolean {
        placesVia = true
        if (!move(at, null)) return false
        val before = result()
        fix(at, null)
        placesVia = false
        if (result() === before || !switchLayer(layer)) return false
        resize(sizes(net, layer))
        return true
    }

    private fun World.itemOn(layer: Int, item: PlacedItem): RoutedItem? = itemsOf(item).firstOrNull { it is Solid && layer in it.layers }

    /** Whether nothing that was laid here since [before] breaks a rule. */
    private fun World.isSoundAfter(before: World): Boolean {
        val old = before.added.toHashSet()
        return added.all { it in old || firstObstacle(it) == null }
    }

    /** The board with what [branch] changed. New items get their ids from [random]. */
    fun boardWith(branch: World, random: Random): Board = RouteCommit(rules.book.facts.board, branch, rules.numbers, random).board()

    private companion object {
        /** How far out of the area things are taken along beyond the largest clearance, as what is laid is wide itself. */
        const val ROOM = 3_000_000

        /** How many things a pair goes around at most. Those that need more hardly ever get there, and take long to find that out. */
        const val PAIR_STEPS = 14
    }
}
