package dittotrace.autorouting

import dittotrace.board.Board
import dittotrace.board.Track
import dittotrace.board.Via
import dittotrace.board.connectivity.Gap
import dittotrace.board.editing.TrackCleaning
import dittotrace.board.editing.cleaned
import dittotrace.board.rules.RuleBook
import dittotrace.board.zones.ZoneFiller
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import dittotrace.work.Progress
import dittotrace.work.StopSign
import kotlin.random.Random

/** What is to be routed, and how. */
data class AutoRouteOptions(
    /** The nets to route, or null for all. */
    val nets: Set<Int>? = null,
    /** The copper layers that tracks can be on, or null for all but those for power. */
    val layers: LayerSet? = null,
)

/** What came of it. */
class AutoRouteResult(
    val board: Board,
    /** How many joints were missing before and are still missing. */
    val wanted: Int,
    val open: Int,
)

/** Routes all nets of the board of [book], or those that are chosen, without breaking any of its rules. */
class AutoRouter(
    private val book: RuleBook,
    private val options: AutoRouteOptions = AutoRouteOptions(),
    private val stop: StopSign = StopSign.NEVER,
    private val progress: Progress = Progress.NONE,
    private val random: Random = Random.Default,
) {
    private val nets = book.facts.board.nets.table.handles.toList().filter { it > 0 && options.nets?.contains(it) != false }

    /** The tracks and vias that were laid here, and may be laid otherwise. */
    private val own = HashSet<Uuid>()

    /** The state of the board, and what is still missing there. */
    private inner class State(val book: RuleBook) {
        val gaps: List<Gap> = book.facts.connectivity.value.let { all -> nets.flatMap { all.wiring(it).gaps } }
    }

    fun run(): AutoRouteResult {
        var state = State(book)
        val wanted = state.gaps.size
        progress.report(0.0)
        state = State(filled(routed(state, Task(nets, options.layers)).book))
        var reach = LEAST_REACH
        val t0 = kotlin.time.TimeSource.Monotonic.markNow()
        fun log(t: String) = println("  $t: ${t0.elapsedNow().inWholeMilliseconds} ms, ${state.gaps.size} gaps: ${state.gaps.map { it.from.node.net }.groupingBy { state.book.facts.netName(it) }.eachCount()}")
        log("first")
        for (attempt in 0 until ATTEMPTS) {
            if (state.gaps.isEmpty()) break
            // What new tracks have cut off from its zone can often be joined again without moving anything.
            state = better(state, routed(state, Task(nets, options.layers, fineness = FINENESS[attempt % FINENESS.size])))
            log("added")
            for (group in groups(state.gaps, reach)) {
                state = better(state, repaired(state, group, reach, FINENESS[attempt % FINENESS.size]))
            }
            log("attempt $attempt, reach $reach")
            if (attempt % 2 == 1) reach = reach * 2
        }
        state = cleaned(state)
        log("cleaned")
        progress.report(1.0)
        return AutoRouteResult(state.book.facts.board, wanted, state.gaps.size)
    }

    /** The one of the two with fewer gaps. Fills take long, so [now] is filled only where it would be the better one as it is. */
    private fun better(before: State, now: State): State {
        if (now.gaps.size >= before.gaps.size) return before
        val filled = State(filled(now.book))
        return if (filled.gaps.size < before.gaps.size) filled else before
    }

    private fun routed(state: State, task: Task): State {
        val before = state.book.facts.board
        val after = Pass(state.book, task, stop, random).run()
        after.items.changesSince(before.items) { _, _, item -> if (item is Track || item is Via) own += item.id }
        return State(state.book.after(after))
    }

    /** [state] without what was laid here and leads nowhere, or not any more. */
    private fun cleaned(state: State): State {
        val board = state.book.facts.board
        val handles = own.mapNotNullTo(HashSet()) { board.handles[it] }
        val cleaning = TrackCleaning(vias = true, merges = true, looseTracks = true, looseVias = true, tracksInPads = true, only = handles)
        val (joined, done) = state.book.facts.connectivity.value.cleaned(cleaning)
        return if (done.isEmpty()) state else State(filled(state.book.after(joined.board)))
    }

    private fun filled(book: RuleBook): RuleBook =
        if (book.facts.zones.none { it.item.rule == null }) book else book.after(ZoneFiller(book, stop).fill().board)

    /** The gaps in groups of those whose surroundings meet, each with the box around it. */
    private fun groups(gaps: List<Gap>, reach: Int): List<Box> {
        val boxes = gaps.mapTo(ArrayList()) { gap -> boxOf(gap.from.at, gap.to.at).inflated(reach) }
        var i = 0
        while (i < boxes.size) {
            val other = (i + 1 until boxes.size).firstOrNull { boxes[it].intersects(boxes[i]) }
            if (other == null) {
                i++
            } else {
                boxes[i] = boxes[i].merged(boxes.removeAt(other))
                i = 0
            }
        }
        return boxes.sortedBy { it.area }
    }

    private fun boxOf(a: Point, b: Point) = Box(minOf(a.x, b.x), minOf(a.y, b.y), maxOf(a.x, b.x), maxOf(a.y, b.y))

    /** [state] with what was laid in [inner] taken up again, and laid anew together with what was missing there. */
    private fun repaired(state: State, inner: Box, reach: Int, fineness: Int): State {
        val outer = inner.inflated(reach)
        val board = state.book.facts.board
        val nets = HashSet<Int>()
        for (gap in state.gaps) if (boxOf(gap.from.at, gap.to.at) in outer) nets += gap.from.node.net
        val bare = board.edited {
            state.book.facts.view.forEach { item ->
                val isLaid = item.item.id in own && item.box.intersects(inner) && item.box in outer
                if (isLaid) {
                    remove(item.key.handle)
                    nets += item.net
                }
            }
        }
        val task = Task(nets, options.layers, outer.inflated(reach / 2), fineness)
        return routed(State(state.book.after(bare)), task)
    }

    private companion object {
        const val LEAST_REACH = 1_500_000
        const val ATTEMPTS = 6
        val FINENESS = listOf(5, 4, 6)
    }
}
