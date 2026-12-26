package dittotrace.autorouting

import dittotrace.board.checks.Violation
import dittotrace.board.editing.TrackCleaning
import dittotrace.board.editing.cleaned
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.PadItem
import dittotrace.geometry.Box
import dittotrace.model.LayerSet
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
    private val repairs = Repairs(scope, stop, random)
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
        for (attempt in 0 until ATTEMPTS) {
            val isGoodEnough = attempt >= LEAST_ATTEMPTS && state.gaps.isEmpty() && state.faults.none { it.severity == Severity.ERROR }
            if (state.score == 0 || isGoodEnough || stop.isUp()) break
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

    /** [state] without the routes that break rules still. Their nets are open then, where there is no other way for them. */
    private fun sound(state: Standing): Standing {
        var now = repairs.added(state, scope.task(care = FULL_CARE))
        var round = 0
        while (round < MOST_DROPS && now.faults.any { it.severity == Severity.ERROR }) {
            val bad = now.faults.filter { it.severity == Severity.ERROR }.flatMapTo(HashSet()) { culprits(now, it, round) }
            val board = now.book.facts.board.edited { bad.forEach(::remove) }
            if (bad.isNotEmpty()) now = cleaned(now.after(now.book.after(board)))
            now = repairs.added(now, scope.task(care = FULL_CARE))
            round++
        }
        return now
    }

    /** The handles of our items that [fault] is about, or of those that come too near to what it is about. */
    private fun culprits(state: Standing, fault: Violation, round: Int): List<Int> {
        val view = state.book.facts.view
        val items = fault.items.mapNotNull { view[it] }
        val own = items.filter(scope::isOurs).map { it.key.handle }
        if (own.isNotEmpty()) return own
        val box = items.filterIsInstance<PadItem>().firstOrNull()?.box ?: Box(fault.at.x, fault.at.y, fault.at.x, fault.at.y)
        val near = box.inflated(NEAR * (round + 1))
        val nets = items.mapTo(HashSet()) { it.net }
        return buildList {
            for (layer in LayerSet.ALL_COPPER) {
                val isMeant = !fault.layer.isCopper || layer == fault.layer
                if (isMeant) view.forEach(layer, near) { if (it.net !in nets && scope.isOurs(it)) add(it.key.handle) }
            }
        }
    }

    private companion object {
        const val LEAST_REACH = 1_500_000
        val ATTEMPTS = Tuning["attempts", 6.0].toInt()

        /** After so many attempts mere warnings are let be. */
        const val LEAST_ATTEMPTS = 2
        const val MOST_DROPS = 4
        const val FULL_CARE = 20

        /** How near tracks are that can cut the spokes of a pad, in nanometres. */
        const val NEAR = 500_000
        val FINENESS = when (Tuning["seq", 0.0].toInt()) { 0 -> listOf(5, 4, 6); 1 -> listOf(4, 2, 5); else -> listOf(3, 5, 2, 4) }
    }
}
