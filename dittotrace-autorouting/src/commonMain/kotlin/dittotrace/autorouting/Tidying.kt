package dittotrace.autorouting

import dittotrace.board.rules.RuleBook
import dittotrace.geometry.Box
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
import dittotrace.geometry.distanceTo
import dittotrace.geometry.simplify
import dittotrace.routing.Effort
import dittotrace.routing.Line
import dittotrace.routing.Optimizer
import dittotrace.routing.RoutedVia
import dittotrace.routing.RoutingBench
import dittotrace.routing.World
import dittotrace.routing.firstObstacle
import dittotrace.work.forEachInParallel
import dittotrace.work.mapInParallel
import dittotrace.work.threadCount
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.fetchAndIncrement

/**
 * Makes [lines] in the [world] shorter and simpler where there is room for that. Several lines are looked at at the same time, each thread
 * with a world of its own that is the same as this one.
 */
internal class Tidying(
    private val book: RuleBook,
    private val world: World,
    private val lines: List<Line>,
    private val vias: List<RoutedVia>,
    /** Whether only the ends of lines are looked at, as detours in the middle have their reason. */
    private val isEndsOnly: Boolean = false,
) {
    /** A world for one thread, with its copies of the lines. */
    private class Desk(val world: World, val lines: List<Line>)

    @OptIn(ExperimentalAtomicApi::class)
    fun run() {
        val desks = if (lines.size < MANY) listOf(Desk(world, lines)) else mapInParallel(threadCount) { desk() }
        var left = lines.indices.toList()
        repeat(ROUNDS) { round ->
            left = left.chunked(BATCH).flatMap { batch ->
                val next = AtomicInt(0)
                val ways = arrayOfNulls<Polyline>(batch.size)
                if (desks.size == 1) {
                    for (i in batch.indices) ways[i] = tidied(desks[0], batch[i], round)
                } else {
                    forEachInParallel(batch.size, { desks[next.fetchAndIncrement()] }) { desk, i ->
                        ways[i] = tidied(desk, batch[i], round)
                    }
                }
                val taken = ArrayList<Box>()
                val news = batch.indices.filter { i -> ways[i].let { it != null && isTaken(lines[batch[i]], it, taken) } }
                if (desks.size > 1) forEachInParallel(desks.size) { d -> for (i in news) desks[d].change(batch[i], checkNotNull(ways[i])) }
                news.map(batch::get)
            }
        }
    }

    private fun desk(): Desk {
        val branch = RoutingBench(book).world.branch()
        val copies = lines.map { line -> Line(line.path.copy(), line.width, line.layers, line.net) }
        copies.forEach(branch::add)
        for (via in vias) branch.add(RoutedVia(via.at, via.form, via.net))
        return Desk(branch, copies)
    }

    private fun Desk.change(number: Int, way: Polyline) {
        val line = lines[number]
        world.remove(line)
        line.path = way.copy()
        world.add(line)
    }

    /** A better way for the line with this [number], or null where there is none. */
    private fun tidied(desk: Desk, number: Int, round: Int): Polyline? {
        val line = desk.lines[number]
        val before = line.path
        desk.world.remove(line)
        val optimizer = Optimizer(desk.world, Effort.MERGE_SEGMENTS or Effort.MERGE_OBTUSE or Effort.SMART_PADS)
        val way = Polyline()
        // The work grows with the square of the length, so long lines are done bit by bit, with other ends in each round.
        val middle = if (isEndsOnly) middleOf(before) else IntRange.EMPTY
        val pieces = if (middle.isEmpty()) pieces(before.size, round) else listOf(0..middle.first, middle, middle.last..before.lastIndex)
        for (piece in pieces.filter { !it.isEmpty() && it.first < it.last }) {
            val part = Line(Polyline().also { for (i in piece) it.add(before[i]) }, line.width, line.layers, line.net)
            if (piece != middle) optimizer.optimize(part)
            for (i in 0 until part.path.size) if (i > 0 || way.size == 0) way.add(part.path[i])
        }
        way.simplify(0)
        desk.world.add(line)
        return way.takeIf { it.size != before.size || it.indices.any { i -> it[i] != before[i] } }
    }

    /** The corners of a line with [count] of them in pieces that share the corners they end on. */
    private fun pieces(count: Int, round: Int): List<IntRange> {
        if (count <= LONGEST + LONGEST / 2) return listOf(0 until count)
        val ends = listOf(0) + ((LONGEST / (round + 1))..(count - 1 - LONGEST / 2) step LONGEST) + (count - 1)
        return ends.zipWithNext { a, b -> a..b }
    }

    /** The corners of [line] from the last one that is near its start to the first one near its end, or none where it is short. */
    private fun middleOf(line: Polyline): IntRange {
        val corners = (0..line.lastIndex).toList()
        val first = cornersNear(corners, line)
        val last = line.lastIndex - cornersNear(corners.asReversed(), line)
        return if (first < last) first..last else IntRange.EMPTY
    }

    /** How many of the [corners] of [line] after the first one are near that. */
    private fun cornersNear(corners: List<Int>, line: Polyline): Int {
        var length = 0.0
        return corners.zipWithNext().takeWhile { (a, b) ->
            length += line[a].distanceTo(line[b])
            length <= END
        }.size
    }

    /** Whether [line] can go this [way] beside those that were changed just before in the boxes of [taken], in which case it does. */
    private fun isTaken(line: Line, way: Polyline, taken: MutableList<Box>): Boolean {
        val box = way.box.inflated(world.largestClearance + line.width)
        val before = line.path
        world.remove(line)
        line.path = way
        val isFree = taken.none { it.intersects(box) } || world.firstObstacle(line) == null
        if (isFree) taken += box else line.path = before
        world.add(line)
        return isFree
    }

    private companion object {
        const val ROUNDS = 2

        /** How much of a line is an end of it at least, in nanometres. */
        const val END = 4_000_000.0

        /** About how many corners of a line are looked at at a time. */
        const val LONGEST = 24

        /** How many lines are looked at before what came of them is put in the worlds, whatever the number of threads. */
        const val BATCH = 128

        /** With fewer lines than this more worlds would not pay. */
        const val MANY = 300
    }
}
