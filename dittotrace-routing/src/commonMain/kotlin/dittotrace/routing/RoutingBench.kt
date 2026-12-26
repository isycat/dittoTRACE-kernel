package dittotrace.routing

import dittotrace.board.Board
import dittotrace.board.rules.RuleBook
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import kotlin.random.Random

/**
 * The things on the board of [book] for work that lays many tracks by itself: it puts them in a branch of [world], and [boardWith]
 * then gives the board with all of them. One thread uses it at a time.
 */
class RoutingBench(book: RuleBook) {
    val rules: BoardRoutingRules = BoardRoutingRules(book, mindsMask = true)
    val world: World = BoardWorld(rules).world(RoutingSettings().cornerMode)

    /** The sizes that the rules want for [net] on [layer]. */
    fun sizes(net: Int, layer: Int): RouteSizes {
        val start = RoutedSegment(Segment(Point.ZERO, Point.ZERO), 0, LayerRange.of(layer), net)
        return SizeFinder(world, rules, SizeChoices(followsTrack = false), start, layer, Point.ZERO).sizes()
    }

    /** The board with what [branch] changed. New items get their ids from [random]. */
    fun boardWith(branch: World, random: Random): Board = RouteCommit(rules.book.facts.board, branch, rules.numbers, random).board()
}
