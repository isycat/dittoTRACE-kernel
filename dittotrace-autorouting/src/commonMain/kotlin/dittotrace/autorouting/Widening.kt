package dittotrace.autorouting

import dittotrace.board.ItemKey
import dittotrace.board.TrackSegment
import dittotrace.board.checks.Violation
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.geometry.CornerMode
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.cornerTrace
import dittotrace.geometry.nearestPoint
import dittotrace.model.Uuid
import dittotrace.work.StopSign
import kotlin.random.Random

/**
 * Gives more copper to where a track only just touches a via or pad of its net that it goes past, as less of it joins them there than the
 * rules ask for. That is done place by place once all is laid, each only where nothing else gets worse by it.
 */
internal class Widening(private val scope: Scope, private val stop: StopSign, private val random: Random) {
    fun of(state: Standing): Standing {
        var now = state
        val tried = HashSet<Pair<Point, Any>>()
        repeat(MOST) {
            val fault = now.allFaults.firstOrNull { it.check == BoardCheck.CONNECTION_WIDTH && tried.add(it.at to it.ids.toSet()) }
            if (fault == null || stop.isUp()) return now
            now = widened(now, fault) ?: now
        }
        return now
    }

    /** [state] without [fault], or null where there is no room for that. */
    private fun widened(state: Standing, fault: Violation): Standing? {
        val items = fault.items.mapNotNull { state.book.facts.view[it] }
        val track = items.filterIsInstance<TrackItem>().firstOrNull { it.item is TrackSegment && scope.isOurs(it) }
        val hub = items.firstOrNull { it is ViaItem || it is PadItem }
        val isMeant = track != null && hub != null && track.net !in scope.withLengths
        return if (isMeant) led(state, track, hub).firstOrNull { isBetter(it, state) } else null
    }

    /**
     * What becomes of [state] when [track] is led to the middle of [hub], one way after the other. What led there before is a way round
     * then, so each of those tracks is left out first, and in the end none.
     */
    private fun led(state: Standing, track: TrackItem, hub: PlacedItem): Sequence<Standing> = sequence {
        val facts = state.book.facts
        val piece = track.item as TrackSegment
        val middle = if (hub is PadItem) hub.placed.center(piece.layer) else (hub as ViaItem).item.at
        val meeting = Segment(piece.start, piece.end).nearestPoint(middle)
        val around = facts.connectivity.value.joinedTo(hub.key).filter { it != track.key && isOurTrack(facts.view[it]) }
        for (startsDiagonal in listOf(true, false)) {
            val way = cornerTrace(middle, meeting, startsDiagonal, CornerMode.MITERED_45)
            val links = (1 until way.size).map { piece.copy(id = Uuid.random(random), start = way[it - 1], end = way[it]) }
            val board = facts.board.edited { links.forEach(::add) }
            for (gone in around.map(::listOf) + listOf(emptyList<ItemKey>())) {
                yield(state.after(pruned(state.book.after(board.edited { gone.forEach { remove(it.handle) } }))))
            }
        }
    }

    private fun isOurTrack(item: PlacedItem?): Boolean = item is TrackItem && scope.isOurs(item)

    /** [book] without those of our tracks and vias that lead nowhere. */
    private fun pruned(book: RuleBook): RuleBook {
        val ours = HashSet<Int>()
        book.facts.view.forEach { if (scope.isOurs(it)) ours += it.key.handle }
        return book.after(book.facts.connectivity.value.pruned(ours).board)
    }

    private fun isBetter(now: Standing, before: Standing): Boolean =
        now.allFaults.size < before.allFaults.size && now.errors <= before.errors && now.allGaps.size <= before.allGaps.size

    private companion object {
        /** So many places are looked at. */
        const val MOST = 20
    }
}
