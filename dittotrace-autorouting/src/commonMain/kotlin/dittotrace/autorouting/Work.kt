package dittotrace.autorouting

import dittotrace.board.Board
import dittotrace.board.checks.Violation
import dittotrace.board.editing.TrackCleaning
import dittotrace.board.editing.cleaned
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.PadItem
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.distanceTo
import dittotrace.model.LayerSet
import dittotrace.model.Severity
import dittotrace.model.Uuid
import dittotrace.work.StopSign
import kotlin.random.Random

/** Lays the nets of a [scope] and mends what is missing or wrong then, until all is right or it gets no better. */
internal class Work(
    private val scope: Scope,
    private val stop: StopSign,
    private val random: Random,
    private val tell: (AutoRouteStatus.Stage, Standing) -> Unit,
    /** Shown what is laid so far while the first ways are looked for. */
    private val hear: ((Glimpse) -> Unit)? = null,
) {
    private val repairs = Repairs(scope, stop, random)
    private val lengths = Lengths(scope, stop, random)
    private val reasons = Reasons(scope, stop)

    /** The board with nothing laid yet. */
    fun first(): Standing {
        val first = scope.first()
        scope.shut = Proof(scope, first, stop).outside()
        return first.with(scope.withAllPieces(first.book))
    }

    /** Whether more of [state] may be joined by a work with other rules. */
    fun mayFindMore(state: Standing): Boolean = state.gaps.isNotEmpty() || OpenJoint.Reason.IMPOSSIBLE in scope.shut.values

    /** What comes of [first] with all laid. */
    fun all(first: Standing): Standing {
        val paired = Pairs(scope, stop, random).laid(first.book)
        val limited = scope.withLengths.filter(scope::has).sorted()
        val task = scope.task().sharing(limited.associateWith { LIMITED_SHARE }, Pace.THRIFTY)
        val laid = clean(Pass(paired, task, stop, random, hear).run())
        val state = first.after(laid)
        tell(AutoRouteStatus.Stage.ROUTING, state)
        if (limited.isNotEmpty()) return finished(matched(first, laid, limited))
        val done = finished(restarted(first, paired, joined(first, paired, repaired(state, LONG_PATIENCE), task)))
        if (done.isSound || done.gaps.isNotEmpty() || scope.isLarge) return done
        // What is wrong in the end is so because of how zones are filled then, which other ways can change.
        val nets = done.faults.flatMap { it.items }.mapNotNullTo(HashSet()) { done.book.facts.view[it]?.net }
        return minOf(done, if (stop.isUp()) done else finished(relaid(first, paired, nets)), compareBy { it.gaps.size + it.errors })
    }

    /** [now], or what comes of [bare] by a plainer [task] where that is better, as tracks that are to look good can leave too little room. */
    private fun joined(first: Standing, bare: RuleBook, now: Standing, task: Task): Standing {
        var best = now
        for (plainer in task.plainer()) {
            if (stop.isUp() || !mayGetBetter(best)) break
            val other = repaired(first.after(clean(Pass(bare, plainer, stop, random).run())), LONG_PATIENCE)
            best = minOf(best, other, compareBy({ it.gaps.size + it.errors }, { it.score }))
        }
        return best
    }

    /** What comes of [board], on which some things were laid by a work with stricter rules, with the rest laid too. */
    fun rest(board: Board): Standing {
        val first = first()
        return finished(repaired(first.after(first.book.after(board)), LONG_PATIENCE))
    }

    /**
     * [state] with its tracks and vias farther from the edge, from pads and from each other, where there is room for that, and joined
     * by enough copper.
     */
    fun eased(state: Standing): Standing =
        if (stop.isUp()) state else Widening(scope, stop, random).of(Easing(scope, stop, random).of(state))

    fun openJoints(state: Standing): List<OpenJoint> = reasons.of(state)

    private fun finished(state: Standing): Standing {
        tell(AutoRouteStatus.Stage.FINISHING, state)
        val stitched = Stitches(scope, stop, random, ::settled).laid(cleaned(sound(cleaned(state))))
        val last = stitched.after(stitched.book, isWhole = true)
        if (last.isSound || stop.isUp()) return last
        // A pad can have too few spokes now that pieces are gone which join nothing.
        val mended = settled(last).let { it.after(it.book, isWhole = true) }
        return minOf(last, mended, compareBy({ it.gaps.size + it.errors }, { it.misses }))
    }

    /**
     * What becomes of [before] with the routes of [book] when the tracks of the nets [limited] are made as long as rules want them. That
     * takes room from others, so both are done in turn until all is right or it gets no better.
     */
    private fun matched(before: Standing, book: RuleBook, limited: List<Int>): Standing {
        var best = mended(before, lengths.matched(book, limited, 0), LONG_PATIENCE)
        var inVain = 0
        var round = 0
        while (best.misses + best.gaps.size + best.errors > 0 && inVain < MOST_MATCHINGS_IN_VAIN && !stop.isUp()) {
            // Where many are wrong still it would take long, and most likely not end with all of them right.
            if (round++ >= MANY_MATCHINGS && best.misses > DETOURS) break
            val state = mended(best, lengths.matched(best.book, limited, DETOURS), 0)
            val gain = compareValuesBy(best, state, { it.gaps.size + it.errors }, { it.misses })
            // What is as good but not the same may lead on.
            if (gain >= 0) best = state
            inVain = if (gain > 0) 0 else inVain + 1
        }
        return best
    }

    /**
     * [before] with the tracks of [longer], and all that came to be in the way of those laid anew. Where that finds no place, tracks may
     * lose their length again in more attempts, of which so many as [patience] may be in vain.
     */
    private fun mended(before: Standing, longer: RuleBook, patience: Int): Standing {
        // Repairs go round what is as long as it is to be, unless that is in the way of the rest.
        val right = scope.kept
        val laid = clean(Pass(longer, scope.task(), stop, random).run())
        var state = repaired(before.after(laid), PATIENCE, right, if (patience == 0) FEW_ATTEMPTS else ATTEMPTS)
        val isNear = state.gaps.size <= FEW_ATTEMPTS && state.misses < before.misses
        if (patience == 0 && !state.isSound && isNear) state = repaired(state, FEW_ATTEMPTS, right, MORE_ATTEMPTS)
        scope.favour(emptySet(), isKept = false)
        // What leads nowhere counts as length too as long as it is there.
        return cleaned(if (state.isSound || patience == 0) state else repaired(state, patience))
    }

    /** [state] with what is open there laid somehow, where tracks that are as long as they are to be stay so if they can. */
    private fun settled(state: Standing): Standing {
        val right = state.limitedRoutes.filter { !it.isTooShort && !it.isTooLong }.flatMapTo(HashSet()) { it.items.map { it.item.id } }
        val now = repaired(repairs.added(state, Effort()), SMALL_PATIENCE, right)
        scope.favour(emptySet(), isKept = false)
        return cleaned(now)
    }

    /**
     * [first], or what comes of [bare] when all is laid anew in favour of what found no way in [first], where that is better. A dense board
     * can come to a state where no small change leads on.
     */
    private fun restarted(before: Standing, bare: RuleBook, first: Standing): Standing {
        var best = first
        val stuck = HashSet<Int>()
        var left = MOST_RESTARTS
        while (left-- > 0 && mayGetBetter(best) && !stop.isUp()) {
            best.gaps.mapTo(stuck) { it.from.node.net }
            val now = relaid(before, bare, stuck)
            if (compareValuesBy(now, best, { it.gaps.size + it.errors }, { it.score }) < 0) best = now
        }
        return best
    }

    /** What comes of [bare], which came from [before], with all laid in favour of [nets]. */
    private fun relaid(before: Standing, bare: RuleBook, nets: Set<Int>): Standing {
        val task = scope.task().sharing(nets.associateWith { FAVOURED_SHARE }, Pace.STEADY)
        return repaired(before.after(clean(Pass(bare, task, stop, random).run())), LONG_PATIENCE)
    }

    /** Whether something is open in [state] only because of others that were laid before, or breaks a rule. */
    private fun mayGetBetter(state: Standing): Boolean = state.errors > 0 || reasons.of(state).any { it.reason == OpenJoint.Reason.NO_ROOM }

    /** [first] with what is missing or wrong there mended, as far as that goes, where so many attempts as [patience] may be in vain. */
    private fun repaired(first: Standing, patience: Int, favoured: Set<Uuid> = emptySet(), attempts: Int = ATTEMPTS): Standing {
        var state = first
        var best = state
        var lastGain = 0
        tell(AutoRouteStatus.Stage.REPAIRING, state)
        for (attempt in 0 until attempts) {
            if (state.score < best.score) lastGain = attempt
            if (state.score <= best.score) best = state
            val inVain = attempt - lastGain
            if (isAtEnd(best, attempt, inVain, patience)) break
            val without = withoutShut(best)
            if (without.gaps.size < best.gaps.size) {
                best = without
                state = without
                lastGain = attempt
            }
            // What new tracks have cut off from its zone can often be joined again without moving anything.
            state = repairs.added(state, Effort(fineness = Repairs.FINENESS[attempt % Repairs.FINENESS.size]))
            scope.favour(favoured, isKept = attempt % Repairs.FORCE_CYCLE != Repairs.FORCE_CYCLE - 1)
            // Where nothing helps any more, a state that is a little worse may lead on.
            val most = if (inVain < SMALL_PATIENCE) state.score else best.score + DRIFT
            state = repairs.around(state, LEAST_REACH shl (attempt / Repairs.FORCE_CYCLE % KINDS_OF_REACH), attempt, most)
            tell(AutoRouteStatus.Stage.REPAIRING, state)
        }
        return withoutShut(if (state.score <= best.score) state else best)
    }

    /** Whether to stop repairing after so many attempts with [best] as what came of it, of which so many as [inVain] were for nothing. */
    private fun isAtEnd(best: Standing, attempt: Int, inVain: Int, patience: Int): Boolean = when {
        best.score == 0 || stop.isUp() || inVain > patience -> true

        best.isSound && attempt >= LEAST_ATTEMPTS -> true

        // Finding out what can never be joined takes a while, but not as long as to go on trying it.
        else -> inVain == SMALL_PATIENCE && !mayGetBetter(best)
    }

    /** [state] without the gaps that are known by now never to close. To try them again takes long, and may spoil the rest. */
    private fun withoutShut(state: Standing): Standing = if (scope.shut.isEmpty()) state else state.with(state.book)

    /** [state] without what was laid here and leads nowhere, or not any more. */
    private fun cleaned(state: Standing): Standing {
        val spared = HashSet<Point>()
        var last = state
        repeat(MOST_CLEANINGS) {
            val book = clean(state.book, spared)
            if (book === state.book) return state
            val clean = state.after(book)
            if (clean.score <= state.score) return clean
            last = clean
            // A short track into a zone can be what a pad needs, though it joins nothing new. All stays as it is near such ones.
            spared += state.lostIn(clean)
        }
        // The little that is lost still can often be joined some other way.
        return repairs.added(last, Effort()).takeIf { it.score <= state.score } ?: state
    }

    /** The places where something is missing or wrong in [other], but not in this. */
    private fun Standing.lostIn(other: Standing): Set<Point> {
        fun places(state: Standing) = state.gaps.flatMapTo(HashSet()) { listOf(it.from.at, it.to.at) }.also { all ->
            state.faults.mapTo(all) { it.at }
        }
        return places(other) - places(this)
    }

    /** [book] without what leads nowhere, but for what is near the places that are [spared]. */
    private fun clean(book: RuleBook, spared: Set<Point> = emptySet()): RuleBook {
        val handles = HashSet<Int>()
        book.facts.view.forEach { item ->
            val isSpared = spared.any { item.box.distanceTo(it) < SPARED }
            if (!isSpared && scope.isOurs(item)) handles += item.key.handle
        }
        val cleaning = TrackCleaning(vias = true, merges = true, tracksInPads = true, only = handles)
        val board = book.facts.connectivity.value.pruned(handles).cleaned(cleaning).first.board
        return if (board === book.facts.board) book else book.after(board)
    }

    /** [state] without the routes that break rules still. Their nets are open then, where there is no other way for them. */
    private fun sound(state: Standing): Standing {
        var now = repairs.added(state, Effort(care = FULL_CARE))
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
        .map { repairs.added(bare, Effort(it, FULL_CARE)) }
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

        /** So many are enough where longer tracks are only tried, as another try is sooner made. */
        const val FEW_ATTEMPTS = 2

        /** So many more are made where that helped, but for one or two lines. */
        const val MORE_ATTEMPTS = 3

        /** After so many in vain it gives up where the lengths of tracks are worked on still. */
        const val PATIENCE = 3

        /** After so many in vain it may get a little worse for a while: by so much. */
        const val SMALL_PATIENCE = 3
        const val DRIFT = 1

        /** After so many in vain it gives up. */
        const val LONG_PATIENCE = 9

        /** How often in a row tracks may be made longer, and what that broke repaired, without any gain. */
        const val MOST_MATCHINGS_IN_VAIN = 2

        /** After so many times it goes on only where few are left that are not right. */
        const val MANY_MATCHINGS = 4

        /** How many tracks that find no room to get longer are laid some other way each time. */
        const val DETOURS = 4

        /** How much of what places cost others is paid by nets whose tracks may not get too long, in percent. */
        const val LIMITED_SHARE = 25

        /** The same for nets that found no way before. */
        const val FAVOURED_SHARE = 50
        const val MOST_RESTARTS = 3
        const val MOST_CLEANINGS = 3

        /** How far around a place nothing is cleaned that gets worse by it. */
        const val SPARED = 1_500_000

        /** After so many attempts mere warnings are let be. */
        const val LEAST_ATTEMPTS = 2
        const val MOST_DROPS = 4
        const val FULL_CARE = 20

        /** How near tracks are that can cut the spokes of a pad, in nanometres. */
        const val NEAR = 500_000
    }
}
