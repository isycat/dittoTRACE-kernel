package dittotrace.autorouting

import dittotrace.board.checks.LimitedRoute
import dittotrace.board.lengths.RouteMeter
import dittotrace.board.rules.partner
import dittotrace.routing.BoardLayerNumbers
import dittotrace.routing.RoutedItem
import dittotrace.routing.RoutedSegment
import dittotrace.routing.RoutingBench
import dittotrace.routing.TurnMaker
import dittotrace.routing.Turns
import dittotrace.routing.World
import dittotrace.routing.firstObstacle
import dittotrace.routing.isGone
import dittotrace.routing.itemsOf

/** Puts turns into the tracks of [start], on a branch of the [bench] that shows its board. */
internal class LengthDesk(private val scope: Scope, start: LengthTry, bench: RoutingBench) {
    val world: World = bench.world.branch()
    private val facts = start.book.facts
    private val limited = start.nets.toSet()
    private val numbers: BoardLayerNumbers = bench.rules.numbers
    private val meter = RouteMeter(facts, start.book.settings)
    private val force = Force(scope)
    private val granted = HashMap<LengthWish, List<Pair<RoutedSegment, Turns>>>()

    /** What tracks were too short by though they had got as much as they wished for. */
    private val extra = HashMap<LengthWish, Double>()
    private val firm = TurnMaker(world)
    private val pushing = TurnMaker(world, ::canGo)

    private fun canGo(item: RoutedItem): Boolean = force.yielding(item) != null && item.net !in limited && facts.partner(item.net) == null

    /** Makes the tracks of [wish] as long as they are to be, or leaves them as they are. Says whether it did. */
    fun grant(wish: LengthWish, pushes: Boolean): Boolean {
        val aim = wish.best + (extra[wish] ?: 0.0)
        val tracks = wish.keys.mapNotNull {
            facts.view[it]
        }.filter { scope.isOurs(it) }.flatMap { world.itemsOf(it) }.filter { !world.isGone(it) }
            .filterIsInstance<RoutedSegment>().sortedByDescending { it.segment.length }.toMutableList()
        val chosen = ArrayList<Pair<RoutedSegment, Turns>>()
        var gained = 0.0
        while (gained < wish.least && tracks.isNotEmpty()) {
            val found = best(tracks, pushes) { track -> lengthFor(wish, aim - gained, track) } ?: break
            val (track, turns) = found
            tracks -= track
            chosen += found
            lay(track, turns)
            gained += amountOf(wish, turns.gain, track)
        }
        granted[wish] = chosen
        if (gained >= wish.least) return true
        revoke(wish)
        return false
    }

    /** Makes the tracks of [wish] anew where those of its routes that are [off] say so. Says whether it did. */
    fun corrected(wish: LengthWish, off: List<LimitedRoute>): Boolean {
        val route = off.maxByOrNull { it.sharedWith(wish) }
        if (route == null || route.sharedWith(wish) == 0 || granted[wish].isNullOrEmpty()) return false
        revoke(wish)
        val aim = if (route.most == Double.MAX_VALUE) route.least else (route.least + route.most) / 2
        extra[wish] = (extra[wish] ?: 0.0) + aim - route.amount
        return grant(wish, false) || grant(wish, true)
    }

    private fun LimitedRoute.sharedWith(wish: LengthWish): Int = items.count { it.key in wish.keys }

    private fun revoke(wish: LengthWish) {
        for ((track, turns) in granted.remove(wish).orEmpty()) {
            world.remove(turns.line)
            // Turns of others can be where these were by now. What finds no place again is laid elsewhere later.
            for (item in listOf(track) + turns.pushed.mapNotNull(force::yielding).toSet()) {
                if (world.firstObstacle(item) == null) world.add(item)
            }
        }
    }

    private fun lay(track: RoutedSegment, turns: Turns) {
        turns.pushed.mapNotNull(force::yielding).toSet().forEach(world::remove)
        world.remove(track)
        world.add(turns.line)
    }

    /** The track that gets longest, or where things are pushed the one that gains most for each of them. */
    private fun best(tracks: List<RoutedSegment>, pushes: Boolean, wanted: (RoutedSegment) -> Long): Pair<RoutedSegment, Turns>? {
        var best: Pair<RoutedSegment, Turns>? = null
        var most = 0.0
        for (track in tracks) {
            val by = wanted(track)
            for (reach in REACHES) {
                val turns = (if (pushes) pushing else firm).of(track, by, reach)?.takeIf(::isInArea) ?: continue
                val worth = minOf(turns.gain, by).toDouble() / (1 + turns.pushed.size)
                if (worth <= most) continue
                best = track to turns
                most = worth
                if (!pushes && turns.gain >= by - SPARE_LENGTH) return best
            }
        }
        return best
    }

    private fun isInArea(turns: Turns): Boolean = scope.options.area?.let { area -> turns.line.path.box in area } != false

    private fun lengthFor(wish: LengthWish, amount: Double, track: RoutedSegment): Long {
        if (!wish.isTime) return amount.toLong()
        val layer = numbers.layer(track.layers.start)
        return meter.profileOf(wish.net)?.let { meter.lengthForDelay(amount, layer, it) }?.toLong() ?: 0
    }

    private fun amountOf(wish: LengthWish, length: Long, track: RoutedSegment): Double {
        if (!wish.isTime) return length.toDouble()
        val perMillimetre = lengthFor(wish, UNIT, track)
        return if (perMillimetre > 0) length * UNIT / perMillimetre else 0.0
    }

    companion object {
        /** How far turns reach out at most, in nanometres. */
        const val FARTHEST = 3_000_000
        private val REACHES = listOf(FARTHEST, 1_000_000)

        /** A delay that is long enough to tell how much of it a track has, in attoseconds. */
        private const val UNIT = 1e9
    }
}
