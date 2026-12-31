package dittotrace.autorouting

import dittotrace.board.Board
import dittotrace.board.edited
import dittotrace.board.rules.RuleBook
import dittotrace.board.zones.teardrops.Teardrops
import dittotrace.work.StopSign
import kotlin.random.Random

/**
 * Routes all nets of the board of a book, or those that are chosen, without breaking any of its rules. What finds no way stays open.
 * When the stop sign goes up the work ends soon with what it has got, which is as sound as the whole would be.
 */
class AutoRouter(
    private val whole: RuleBook,
    private val options: AutoRouteOptions = AutoRouteOptions(),
    private val stop: StopSign = StopSign.NEVER,
    private val random: Random = Random.Default,
    private val listener: (AutoRouteStatus) -> Unit = {},
) {
    /** Teardrops follow from tracks, so none that is there now joins anything: it may be gone or elsewhere once there are new tracks. */
    private val teardrops = whole.facts.board.let { board ->
        if (board.hasOldTeardrops) emptyList() else whole.facts.zones.filter { it.item.teardrop != null && it.parent == null }
    }
    private val book: RuleBook = if (teardrops.isEmpty()) {
        whole
    } else {
        whole.after(whole.facts.board.edited { teardrops.forEach { remove(it.key.handle) } })
    }
    private var wanted = 0

    fun run(): AutoRouteResult {
        // Nothing may be laid across the edge, also where no rule says how far from it things have to be.
        val asked = maxOf(book.settings.least.edgeClearance, 0)
        val careful = work(maxOf(asked, options.edge)) { now ->
            // This is where most of the time goes.
            listener(AutoRouteStatus(AutoRouteStatus.Stage.ROUTING, wanted, minOf(now.open, wanted), now.vias, 0, now.board))
        }
        val first = careful.first()
        wanted = first.allGaps.size
        tell(AutoRouteStatus.Stage.ROUTING, first)
        var last = careful
        var state = careful.all(first)
        if (careful.mayFindMore(state) && asked < options.edge && !stop.isUp()) {
            last = work(asked)
            state = last.rest(state.book.facts.board)
        }
        state = last.eased(state)
        val done = AutoRouteResult(withTeardrops(state.book), wanted, last.openJoints(state), state.vias, state.allFaults)
        tell(AutoRouteStatus.Stage.FINISHING, state)
        return done
    }

    /** The work with things so far from the [edge] of the board at least, but where rules for some of them ask for something else. */
    private fun work(edge: Int, hear: ((Glimpse) -> Unit)? = null): Work {
        val settings = book.settings.let { it.copy(least = it.least.copy(edgeClearance = edge)) }
        return Work(Scope(RuleBook(book.facts, settings, book.userRules), options), stop, random, ::tell, hear)
    }

    /** The board of [now], with teardrops for its tracks if it had any before. */
    private fun withTeardrops(now: RuleBook): Board = when {
        teardrops.isEmpty() -> now.facts.board
        now.facts.board === book.facts.board -> whole.facts.board
        else -> Teardrops(now).filled().board
    }

    private fun tell(stage: AutoRouteStatus.Stage, state: Standing) =
        listener(AutoRouteStatus(stage, wanted, state.allGaps.size, state.vias, state.faults.size, state.book.facts.board))
}
