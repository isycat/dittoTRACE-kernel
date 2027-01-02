package dittotrace.board.generators

import dittotrace.board.Board
import dittotrace.board.Generator
import dittotrace.board.TrackSegment
import dittotrace.board.length
import dittotrace.board.lengths.EqualNets
import dittotrace.board.lengths.NetList
import dittotrace.board.lengths.amountOf
import dittotrace.board.lengths.equalNets
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.Verdict
import dittotrace.board.rules.partner
import dittotrace.board.view.TrackItem
import dittotrace.geometry.Segment
import dittotrace.geometry.resized
import dittotrace.routing.MeanderSettings
import dittotrace.routing.TuneMode
import dittotrace.routing.TuneResult
import dittotrace.routing.TuneTarget
import kotlin.math.abs
import kotlin.random.Random

/** The [board] with waves in the tracks of nets that were too short beside those they are to be equal to, and those that still are. */
class EqualMatch(val board: Board, val short: List<Int>)

/** What the tracks of a net are to come to: a length, or a delay where it [isInTime]. */
internal class EqualTarget(val amount: TuneTarget, val isInTime: Boolean)

internal fun MeanderSettings.withTarget(target: EqualTarget): MeanderSettings =
    if (target.isInTime) copy(delay = target.amount, isInTime = true) else copy(length = target.amount, isInTime = false)

/**
 * What the tracks of [nets], one or the two of a pair, are to come to for their class. Null where that doesn't ask for equal lengths or
 * there is nothing to measure against. Of a pair it is what the longer one comes to once the shorter one is long enough.
 */
internal fun RuleBook.equalTarget(nets: List<Int>, list: NetList = NetList(facts, settings)): EqualTarget? {
    val group = groupOf(nets.first(), list) ?: return null
    return group.takeIf { skewOf(nets.first(), null) != null }?.targetOf(nets, list)
}

private fun RuleBook.groupOf(net: Int, list: NetList): EqualNets? = list.equalNets(facts).find { all -> all.nets.any { it.net == net } }

/** What [net] may differ by from the others of its class, or from its [partner], where the class says so and no other rule. */
private fun RuleBook.skewOf(net: Int, partner: Int?): Verdict? {
    val track = trackOf(net) ?: return null
    val verdict = Judge(this).verdict(ConstraintKind.SKEW, track, partner?.let(::trackOf), track.item.layer)
    return verdict.takeIf { it.rule?.equalClass?.isNotEmpty() == true }
}

private fun RuleBook.trackOf(net: Int): TrackItem? {
    var track: TrackItem? = null
    facts.view.forEach { if (it is TrackItem && it.net == net) track = it }
    return track
}

private fun EqualNets.targetOf(own: List<Int>, list: NetList): EqualTarget? {
    val (tuned, others) = nets.partition { it.net in own }
    val most = others.mapNotNull { it.amount }.maxOrNull() ?: return null
    val amounts = tuned.map { it.amount ?: return null }
    // What of a chain is on other nets is there already.
    val there = own.mapNotNull(list::get).maxOf { if (rule.isInTime) it.length.delay else it.length.total }
    val least = maxOf(0L, (there + most - within - amounts.min()).toLong())
    val wanted = least + minOf(within / 2L, if (rule.isInTime) SPARE_DELAY else SPARE)
    return EqualTarget(TuneTarget(least, wanted, maxOf(wanted, (there + most - amounts.max()).toLong())), rule.isInTime)
}

/** How much more than the least waves add, as measuring is not all that exact: a length, and a delay of about as much. */
private const val SPARE = 20_000L
private const val SPARE_DELAY = 120_000L

/**
 * Puts waves into those of [nets] that are too short for what their classes ask, so that they are just long enough: into the track of each,
 * or into both of each pair, or into the shorter one of each pair so that it is as long as the other, as [mode] says. Waves that were made
 * for this before are made anew, or go where they aren't needed any more. The waves follow the class from then on: each later edit of them
 * asks it again. Nets whose classes ask for nothing stay as they are. Where [places] has a part of a straight track for a net, its waves go
 * there and nowhere else.
 */
fun RuleBook.withEqualLengths(
    nets: List<Int>,
    waves: MeanderSettings = MeanderSettings(),
    mode: TuneMode = TuneMode.TRACK,
    random: Random = Random.Default,
    places: Map<Int, Segment> = emptyMap(),
): EqualMatch {
    val lanes = nets.distinct().mapNotNull { net ->
        val partner = facts.partner(net)
        when {
            mode == TuneMode.TRACK -> listOf(net).takeIf { skewOf(net, null) != null }
            partner == null -> null
            else -> listOf(net, partner).sorted().takeIf { skewOf(net, partner.takeIf { mode == TuneMode.SKEW }) != null }
        }
    }.distinct()
    val names = lanes.flatten().mapTo(HashSet()) { facts.board.nets.name(it) }
    val old = facts.board.all<Generator>().filter { made ->
        TuningPattern.of(made)?.let { !it.overridesRules && it.mode == mode && it.net in names } == true
    }.toList()
    val straight = old.fold(this) { book, made -> book.after(book.withoutPattern(made, random)) }
    return EqualWaves(waves, mode, random, places).on(straight, lanes)
}

/** Puts waves that look like [waves] into tracks for what the classes of their nets ask. */
private class EqualWaves(
    private val waves: MeanderSettings,
    private val mode: TuneMode,
    private val random: Random,
    private val places: Map<Int, Segment>,
) {
    /** Lengthens each of the [lanes]: a net, or the two nets of a pair. */
    fun on(from: RuleBook, lanes: List<List<Int>>): EqualMatch {
        var book = from
        var list = NetList(book.facts, book.settings)
        val short = ArrayList<Int>()
        for (lane in lanes) {
            val less = book.shortOf(lane, list)
            if (less.isEmpty()) continue
            val next = lengthened(book, lane, less.first(), list)
            if (next == null) {
                short += less
            } else {
                book = book.after(next)
                list = list.after(book.facts)
            }
        }
        return EqualMatch(book.facts.board, short)
    }

    /** Those of [lane] that are too short, the shortest first. */
    private fun RuleBook.shortOf(lane: List<Int>, list: NetList): List<Int> {
        if (mode == TuneMode.SKEW) {
            val rule = facts.netClass(lane[0]).classes.first().equalLengths
            val amounts = lane.map { net -> list[net]?.let { list.amountOf(it, rule) } ?: return emptyList() }
            val most = skewOf(lane[0], lane[1])?.most ?: return emptyList()
            return if (abs(amounts[0] - amounts[1]) <= most) emptyList() else listOf(lane[amounts.indexOf(amounts.min())])
        }
        val group = groupOf(lane[0], list) ?: return emptyList()
        val rest = group.nets.filter { it.net !in lane }.mapNotNull { it.amount }.maxOrNull() ?: return emptyList()
        return group.nets.filter { it.net in lane && (it.amount ?: rest) < rest - group.within }.sortedBy { it.amount }.map { it.net }
    }

    /** The board with waves in one of the straight tracks of [net], or null where none of them has room for what is missing. */
    private fun lengthened(book: RuleBook, lane: List<Int>, net: Int, list: NetList): Board? {
        // One of a pair is compared with the other, which the pattern asks the rules about itself.
        val target = if (mode == TuneMode.SKEW) null else book.equalTarget(lane, list) ?: return null
        val straight = ArrayList<TrackSegment>()
        book.facts.view.forEach { item -> ((item as? TrackItem)?.item as? TrackSegment)?.takeIf { it.net == net }?.let(straight::add) }
        val place = lane.firstNotNullOfOrNull(places::get)
        val tried = if (place == null) {
            straight.sortedByDescending { it.length }.take(TRIES).flatMap(::stretches)
        } else {
            listOfNotNull(straight.partAt(place))
        }
        return tried.firstNotNullOfOrNull { (track, along) ->
            val wanted = TuningPattern(
                mode,
                track.layer,
                along.a,
                along.b,
                target?.let(waves::withTarget) ?: waves,
                overridesRules = target != null,
                net = book.facts.board.nets.name(net),
            )
            val generator = wanted.addTo(newGenerator(TuningPattern.TYPE, TuningPattern.NAME, random))
            val edit = PatternEdit(book, generator, random)
            if (edit.lay(wanted) != null || edit.pattern.fit != TuneResult.Fit.TUNED) return@firstNotNullOfOrNull null
            val made = edit.board()
            val now = book.after(made)
            made.takeIf { now.shortOf(lane, list.after(now.facts)).isEmpty() }?.followingRules(generator)
        }
    }

    /** Where on [track] waves are tried. Those of a pair have to begin where they fit, which is not right beside its pads. */
    private fun stretches(track: TrackSegment): List<Pair<TrackSegment, Segment>> {
        val way = track.end - track.start
        val insets = if (mode == TuneMode.PAIR) INSETS.filter { it < track.length / 2 } else INSETS.take(1)
        return insets.map { track to Segment(track.start + way.resized(it), track.end - way.resized(it)) }
    }

    private companion object {
        val INSETS = listOf(0, 1_000_000, 2_000_000)

        /** How many tracks of a net, the longest first, are tried. */
        const val TRIES = 4
    }
}

/** This with the waves of [made] for the rules from now on, and no longer for the length that they were made for. */
private fun Board.followingRules(made: Generator): Board = edited {
    val handle = handles[made.id] ?: return@edited
    val item = items[handle] as Generator
    TuningPattern.of(item)?.let { set(handle, it.copy(overridesRules = false).addTo(item)) }
}
