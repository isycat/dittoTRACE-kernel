package dittotrace.autorouting

import dittotrace.board.checks.Violation
import dittotrace.board.editing.TrackCleaning
import dittotrace.board.editing.cleaned
import dittotrace.board.rules.RuleBook
import dittotrace.geometry.Box
import dittotrace.model.Severity
import dittotrace.work.StopSign
import kotlin.random.Random

/**
 * Routes all nets of the board of a book, or those that are chosen, without breaking any of its rules. What finds no way stays open.
 * When the stop sign goes up the work ends soon with what it has got, which is as sound as the whole would be.
 */
class AutoRouter(
    private val book: RuleBook,
    private val options: AutoRouteOptions = AutoRouteOptions(),
    private val stop: StopSign = StopSign.NEVER,
    private val random: Random = Random.Default,
    private val listener: (AutoRouteStatus) -> Unit = {},
) {
    private val scope = Scope(book, options)
    private var wanted = 0

    fun run(): AutoRouteResult {
        var state = scope.first()
        wanted = state.gaps.size
        tell(AutoRouteStatus.Stage.ROUTING, state)
        state = cleaned(state.after(Pass(state.book, scope.task(), stop, random).run()))
        tell(AutoRouteStatus.Stage.REPAIRING, state)
        state = repaired(state)
        tell(AutoRouteStatus.Stage.FINISHING, state)
        state = sound(cleaned(state))
        state = state.after(state.book, isWhole = true)
        val reasons = Reasons(scope, options, stop)
        val done = AutoRouteResult(state.book.facts.board, wanted, reasons.of(state), state.vias, state.allFaults)
        tell(AutoRouteStatus.Stage.FINISHING, state)
        return done
    }

    private fun tell(stage: AutoRouteStatus.Stage, state: Standing) =
        listener(AutoRouteStatus(stage, wanted, state.gaps.size, state.vias, state.faults.size))

    private fun repaired(first: Standing): Standing {
        var state = first
        val repairs = Repairs(scope, stop, random)
        for (attempt in 0 until ATTEMPTS) {
            if (state.score == 0 || stop.isUp()) break
            val fineness = FINENESS[attempt % FINENESS.size]
            // What new tracks have cut off from its zone can often be joined again without moving anything.
            state = repairs.added(state, scope.task(fineness = fineness))
            state = repairs.around(state, LEAST_REACH shl (attempt / 2), fineness, attempt)
            tell(AutoRouteStatus.Stage.REPAIRING, state)
        }
        return state
    }

    /** [state] without what was laid here and leads nowhere, or not any more. */
    private fun cleaned(state: Standing): Standing {
        val handles = HashSet<Int>()
        state.book.facts.view.forEach { if (scope.isOurs(it)) handles += it.key.handle }
        val cleaning = TrackCleaning(vias = true, merges = true, looseTracks = true, looseVias = true, tracksInPads = true, only = handles)
        val (joined, done) = state.book.facts.connectivity.value.cleaned(cleaning)
        return if (done.isEmpty()) state else state.after(state.book.after(joined.board))
    }

    /** [state] without the routes that break rules still. Their nets are open then. */
    private fun sound(state: Standing): Standing {
        var now = state
        for (round in 0 until MOST_DROPS) {
            val bad = now.faults.filter { it.severity == Severity.ERROR }.flatMapTo(HashSet()) { culprits(now, it, round) }
            if (bad.isEmpty()) break
            val board = now.book.facts.board.edited { bad.forEach(::remove) }
            now = cleaned(now.after(now.book.after(board)))
        }
        return now
    }

    /** The handles of our items that [fault] is about, or of those near to it where there are none. */
    private fun culprits(state: Standing, fault: Violation, round: Int): List<Int> {
        val view = state.book.facts.view
        val own = fault.items.mapNotNull { view[it] }.filter(scope::isOurs).map { it.key.handle }
        if (own.isNotEmpty()) return own
        val near = Box(fault.at.x, fault.at.y, fault.at.x, fault.at.y).inflated(LEAST_REACH * (round + 1))
        return buildList { view.forEach { if (scope.isOurs(it) && it.box.intersects(near)) add(it.key.handle) } }
    }

    private companion object {
        const val LEAST_REACH = 1_500_000
        const val ATTEMPTS = 6
        const val MOST_DROPS = 5
        val FINENESS = listOf(5, 4, 6)
    }
}
