package dittotrace.board.generators

import dittotrace.board.Board
import dittotrace.board.TrackSegment
import dittotrace.board.length
import dittotrace.board.lengths.ChainState
import dittotrace.board.lengths.NetList
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.TrackItem
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.routing.MeanderSettings
import dittotrace.routing.TuneMode
import dittotrace.routing.TuneResult
import dittotrace.routing.TuneTarget
import kotlin.math.abs
import kotlin.random.Random

/** The [board] with its nets matched to [length], and the nets that are still [short] because their tracks have no room for more turns. */
class LengthMatch(val board: Board, val length: Long, val short: List<Int>)

/**
 * Gives all of [nets] the same length, that of the longest or [wanted], with a tuning pattern on the longest straight track of each.
 * A net that is in a chain counts with all of the chain, so with the resistor in its way and what comes after it. Where [places] has a
 * part of a straight track for a net, its pattern goes there and nowhere else.
 */
fun RuleBook.withMatchedLengths(
    nets: List<Int>,
    wanted: Long? = null,
    settings: MeanderSettings = MeanderSettings(),
    random: Random = Random.Default,
    places: Map<Int, Segment> = emptyMap(),
): LengthMatch {
    val state = NetList(facts, this.settings)
    val chains = state.chains.associateBy(ChainState::name)
    val lengths = nets.distinct().associateWith { net ->
        val own = checkNotNull(state[net]) { "no such net" }
        chains[own.chain]?.length ?: own.length.total
    }
    val goal = wanted ?: lengths.values.maxOrNull()?.toLong() ?: 0
    var book = this
    val short = ArrayList<Int>()
    val matcher = Matcher(settings, random)
    for ((net, length) in lengths) {
        val missing = goal - length.toLong()
        if (missing <= TOLERANCE) continue
        val next = matcher.lengthened(book, net, checkNotNull(state[net]).length.total.toLong() + missing, places[net])
        if (next == null) short += net else book = book.after(next)
    }
    return LengthMatch(book.facts.board, goal, short)
}

/** Lengths that differ by less than this, in nanometres, count as the same. */
private const val TOLERANCE = 100_000

/** The one of these tracks that [place] lies on, with the part of it that is meant, or null where nothing of them is left there. */
internal fun List<TrackSegment>.partAt(place: Segment): Pair<TrackSegment, Segment>? {
    fun TrackSegment.away(p: Point) = Segment(start, end).squaredDistanceTo(p)
    val track = minByOrNull { it.away(place.a) + it.away(place.b) } ?: return null
    val whole = Segment(track.start, track.end)
    val part = Segment(whole.nearestPoint(place.a), whole.nearestPoint(place.b))
    return if (part.isPoint) null else track to part
}

private class Matcher(private val settings: MeanderSettings, private val random: Random) {
    /** The board with [net] made [length] long, or null where none of its straight tracks, or not its [place], has room for that. */
    fun lengthened(book: RuleBook, net: Int, length: Long, place: Segment?): Board? {
        val straight = ArrayList<TrackSegment>()
        book.facts.view.forEach { item -> ((item as? TrackItem)?.item as? TrackSegment)?.takeIf { it.net == net }?.let(straight::add) }
        val tried = if (place == null) {
            straight.sortedByDescending { it.length }.take(TRIES).map { it to Segment(it.start, it.end) }
        } else {
            listOfNotNull(straight.partAt(place))
        }
        return tried.firstNotNullOfOrNull { (track, along) -> lengthened(book, track, along, length) }
    }

    private fun lengthened(book: RuleBook, track: TrackSegment, along: Segment, length: Long): Board? {
        val wanted = TuningPattern(
            mode = TuneMode.TRACK,
            layer = track.layer,
            start = along.a,
            end = along.b,
            settings = settings.copy(length = TuneTarget.of(length), isInTime = false),
            overridesRules = true,
            net = book.facts.board.nets.name(track.net),
        )
        val edit = PatternEdit(book, wanted.addTo(newGenerator(TuningPattern.TYPE, TuningPattern.NAME, random)), random)
        val isLaid = edit.lay(wanted) == null
        if (!isLaid || edit.pattern.fit != TuneResult.Fit.TUNED) return null
        val board = edit.board()
        // The router measures the way from pad to pad. Where the net branches, all of it has to come to the length.
        val now = NetList(book.after(board).facts, book.settings)[track.net] ?: return null
        return board.takeIf { abs(now.length.total - length) <= 2 * TOLERANCE }
    }

    private companion object {
        /** How many tracks of a net, the longest first, are tried. */
        const val TRIES = 4
    }
}
