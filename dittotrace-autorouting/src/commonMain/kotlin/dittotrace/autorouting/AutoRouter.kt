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
        val paired = if (System.getenv("NP") != null) state.book else Pairs(scope, stop, random).laid(state.book)
        state = state.after(clean(Pass(paired, scope.task(), stop, random).run()))
        tell(AutoRouteStatus.Stage.REPAIRING, state)
        state = repaired(state)
        tell(AutoRouteStatus.Stage.FINISHING, state)
        state = cleaned(state)
        state = cleaned(sound(state))
        state = state.after(state.book, isWhole = true)
        val reasons = Reasons(scope, options, stop)
        val done = AutoRouteResult(state.book.facts.board, wanted, reasons.of(state), state.vias, state.allFaults)
        tell(AutoRouteStatus.Stage.FINISHING, state)
        return done
    }

    private val dbg = kotlin.time.TimeSource.Monotonic.markNow()
    private fun tell(stage: AutoRouteStatus.Stage, state: Standing) = println("DBG $stage ${dbg.elapsedNow().inWholeSeconds}s gaps ${state.gaps.size} errors ${state.errors} faults ${state.faults.size} vias ${state.vias}").also {
        listener(AutoRouteStatus(stage, wanted, state.gaps.size, state.vias, state.faults.size)) }

    private fun repaired(first: Standing): Standing {
        var state = first
        var best = state.score
        var lastGain = 0
        for (attempt in 0 until ATTEMPTS) {
            if (state.score < best) {
                best = state.score
                lastGain = attempt
            }
            if (attempt - lastGain > (if (state.gaps.isEmpty() && state.errors == 0) PATIENCE else LONG_PATIENCE)) break
            val isGoodEnough = attempt >= LEAST_ATTEMPTS && state.gaps.isEmpty() && state.errors == 0
            if (state.score == 0 || isGoodEnough || stop.isUp()) break
            // What new tracks have cut off from its zone can often be joined again without moving anything.
            state = repairs.added(state, scope.task(fineness = Repairs.FINENESS[attempt % Repairs.FINENESS.size]))
            state = repairs.around(state, LEAST_REACH shl (attempt % KINDS_OF_REACH), attempt)
            tell(AutoRouteStatus.Stage.REPAIRING, state)
        }
        return state
    }

    /** [state] without what was laid here and leads nowhere, or not any more. */
    private fun cleaned(state: Standing): Standing {
        val spared = HashSet<Int>()
        repeat(MOST_CLEANINGS) {
            val book = clean(state.book, spared)
            if (book === state.book) return state
            val clean = state.after(book)
            if (clean.score <= state.score) return clean
            // A short track into a zone can be what a pad needs, though it joins nothing new. Nets with such ones stay as they are.
            spared += state.lostIn(clean)
        }
        return state
    }

    /** The nets that have more missing or wrong in [other] than in this. */
    private fun Standing.lostIn(other: Standing): Set<Int> {
        fun counts(state: Standing): Map<Int, Int> {
            val nets = state.gaps.map { it.from.node.net } +
                state.faults.flatMap { fault -> fault.items.mapNotNull { state.book.facts.view[it]?.net }.distinct() }
            return nets.groupingBy { it }.eachCount()
        }
        val before = counts(this)
        return counts(other).filter { (net, count) -> count > (before[net] ?: 0) }.keys
    }

    /** [book] without what leads nowhere, but for the nets that are [spared]. */
    private fun clean(book: RuleBook, spared: Set<Int> = emptySet()): RuleBook {
        val handles = HashSet<Int>()
        book.facts.view.forEach { if (it.net !in spared && scope.isOurs(it)) handles += it.key.handle }
        val cleaning = TrackCleaning(vias = true, merges = true, tracksInPads = true, only = handles)
        val board = book.facts.connectivity.value.pruned(handles).cleaned(cleaning).first.board
        return if (board === book.facts.board) book else book.after(board)
    }

    /** [state] without the routes that break rules still. Their nets are open then, where there is no other way for them. */
    private fun sound(state: Standing): Standing {
        var now = repairs.added(state, scope.task(care = FULL_CARE))
        var round = 0
        while (round < MOST_DROPS && now.errors > 0) {
            val bad = now.faults.filter { it.severity == Severity.ERROR }.flatMapTo(HashSet()) { culprits(now, it, round) }
            val board = now.book.facts.board.edited { bad.forEach(::remove) }
            val bare = if (bad.isEmpty()) now else cleaned(now.after(now.book.after(board)))
            if (bare.errors < now.errors) now = filledUp(bare)
            round++
        }
        return now
    }

    /** [bare] with what is missing laid some other way, if there is one that breaks no more rules. */
    private fun filledUp(bare: Standing): Standing = Repairs.FINENESS.asSequence()
        .map { repairs.added(bare, scope.task(fineness = it, care = FULL_CARE)) }
        .firstOrNull { it.errors <= bare.errors && it.gaps.size < bare.gaps.size } ?: bare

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
        /** How far around what is wrong things are laid anew: this, twice or four times that. */
        const val LEAST_REACH = 1_500_000
        const val KINDS_OF_REACH = 3
        const val ATTEMPTS = 40

        /** After so many attempts mere warnings are let be. */
        const val PATIENCE = 4

        /** After so many in vain it gives up. */
        const val LONG_PATIENCE = 9
        const val MOST_CLEANINGS = 4
        const val LEAST_ATTEMPTS = 2
        const val MOST_DROPS = 4
        const val FULL_CARE = 20

        /** How near tracks are that can cut the spokes of a pad, in nanometres. */
        const val NEAR = 500_000
    }
}
