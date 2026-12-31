package dittotrace.board.generators

import dittotrace.board.Board
import dittotrace.board.Generator
import dittotrace.board.Track
import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.find
import dittotrace.board.lengths.ChainMeter
import dittotrace.board.lengths.RouteMeter
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.partner
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.drawing.addTo
import dittotrace.geometry.Arc
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
import dittotrace.geometry.isArcSegment
import dittotrace.geometry.isOnEdge
import dittotrace.geometry.nearestPoint
import dittotrace.geometry.splitBetween
import dittotrace.geometry.squaredDistanceTo
import dittotrace.model.Layer
import dittotrace.model.Uuid
import dittotrace.routing.LinkedItem
import dittotrace.routing.RouteRefusal
import dittotrace.routing.Router
import dittotrace.routing.RoutingLimits
import dittotrace.routing.TuneMode
import dittotrace.routing.TuneTarget
import dittotrace.routing.Tuner
import dittotrace.routing.itemOf
import dittotrace.routing.replaceWay
import dittotrace.routing.startTuning
import kotlin.random.Random

/**
 * An edit of a tuning pattern: [generator] is new or on the board of [book]. The pattern can be laid out again and again until
 * it is as wanted. The board stays as it is, [board] is what it is to be.
 */
class PatternEdit(book: RuleBook, private val generator: Generator, private val random: Random = Random.Default) {
    // The router leaves what generators have made alone, so the turns belong to none while they are edited.
    private val router = Router(book.after(book.facts.board.withMembers(emptyList())), random = random)
    private var path: List<Polyline> = emptyList()

    /** The pattern as it was laid out last. */
    var pattern: TuningPattern = checkNotNull(TuningPattern.of(generator)) { "not a tuning pattern" }
        private set

    /** The board without the turns, the tracks as straight as they were before. */
    val bare: Board

    init {
        straighten()
        bare = router.board
    }

    private fun partnerNet(net: Int): Int? = router.book.facts.partner(net)

    private fun Board.withMembers(members: List<Uuid>): Board =
        edited { handles[generator.id]?.let { set(it, generator.copy(members = members)) } }

    private fun straighten() {
        val board = router.board
        val net = board.nets.find(pattern.net)
        val ways = listOfNotNull(
            pattern.line?.takeIf { it.size > 1 }?.to(net),
            pattern.partnerLine?.takeIf { it.size > 1 && pattern.mode == TuneMode.PAIR }?.to(net?.let(::partnerNet)),
        )
        if (generator.id !in board.handles || ways.isEmpty()) return
        val left = ways.filterNot { (way, on) -> router.replaceWay(way, pattern.layer, on) }
        val now = router.board
        val turns = now.membersOf(generator).filterIsInstance<Track>()
        if (left.isEmpty() || turns.isEmpty()) return
        val width = turns.minOf { it.width }
        val straight = left.flatMap { (way, on) -> tracks(way, on ?: turns.first().net, width) }
        router.sync(
            router.book.after(
                now.edited {
                    for (track in turns) now.handles[track.id]?.let(::remove)
                    straight.forEach(::add)
                },
            ),
        )
    }

    private fun tracks(way: Polyline, net: Int, width: Int): List<Track> = buildList {
        for (arc in way.arcs) add(TrackArc(Uuid.random(random), arc.start, arc.mid, arc.end, width, pattern.layer, net))
        for (i in 0 until way.segmentCount) {
            if (way.isArcSegment(i)) continue
            val side = way.segment(i)
            add(TrackSegment(Uuid.random(random), side.a, side.b, width, pattern.layer, net))
        }
    }

    private fun trackAt(p: Point, net: Int?): TrackItem? {
        var best: TrackItem? = null
        var nearest = Long.MAX_VALUE
        router.book.facts.view.forEach { item ->
            val isFit = item is TrackItem && item.item.layer == pattern.layer && (net == null || item.net == net)
            val distance = if (isFit) lineOf(item).nearestPoint(p).squaredDistanceTo(p) else return@forEach
            if (distance < nearest) {
                nearest = distance
                best = item
            }
        }
        return best
    }

    private fun lineOf(item: TrackItem): Polyline = Polyline().also { line ->
        when (val track = item.item) {
            is TrackSegment -> {
                line.add(track.start)
                line.add(track.end)
            }

            is TrackArc -> line.add(Arc(track.start, track.mid, track.end, 0))
        }
    }

    /** Lays the turns out as [wanted] says. Gives why that is not possible, or null. */
    fun lay(wanted: TuningPattern): RouteRefusal? {
        router.stop()
        val track = trackAt(wanted.start, router.board.nets.find(wanted.net))
        val item = track?.let(router::itemOf) as? LinkedItem ?: return RouteRefusal.NOTHING_THERE
        val ruled = if (wanted.overridesRules) wanted else wanted.withRuleTargets(track)
        val start = lineOf(track).nearestPoint(wanted.start)
        router.startTuning(start, item, wanted.mode, ruled.settings.copy(keepsEnds = true))?.let { return it }
        val isLaid = lay(track, start, ruled, checkNotNull(router.tuning))
        if (!isLaid) router.stop()
        return if (isLaid) null else RouteRefusal.NOTHING_THERE
    }

    /** Tunes from [start] to the end of [ruled], and tells whether those are apart. */
    private fun lay(track: TrackItem, start: Point, ruled: TuningPattern, tuning: Tuner): Boolean {
        val lines = tuning.traces.map { it.path }
        val own = tuning.traces.indexOfFirst { it.net == track.net }
        val end = lines[own].nearestPoint(ruled.end)
        if (start == end) return false
        val straight = lines.map { it.splitBetween(it.nearestPoint(start), it.nearestPoint(end)).between }
        router.move(end)
        path = tuning.traces.map { line ->
            line.path.splitBetween(line.path.nearestPoint(start), line.path.nearestPoint(end)).between
        }
        pattern = ruled.copy(
            start = start,
            end = end,
            line = straight[own],
            partnerLine = straight.getOrNull(1 - own).takeIf { ruled.mode == TuneMode.PAIR },
            trackWidth = tuning.form.width,
            gap = tuning.form.gap,
            net = router.board.nets.name(track.net),
            length = if (ruled.settings.isInTime) tuning.result.delay else tuning.result.length,
            fit = tuning.result.fit,
        )
        return true
    }

    private fun TuningPattern.withRuleTargets(track: TrackItem): TuningPattern {
        val judge = Judge(router.book)
        val partner = partnerNet(track.net)?.let { trackAt(start, it) }.takeIf { mode != TuneMode.TRACK }
        fun ask(kind: ConstraintKind): Pair<TuneTarget, Boolean>? {
            val verdict = judge.verdict(kind, track, partner, layer)
            if (verdict.isEmpty || verdict.isIgnored) return null
            val limits = RoutingLimits(
                least = verdict.least.takeIf { verdict.hasLeast },
                preferred = verdict.wanted.takeIf { verdict.hasWanted },
                most = verdict.most.takeIf { verdict.hasMost },
            )
            return TuneTarget.of(limits) to (verdict.constraint?.isTime == true)
        }
        val meter = RouteMeter(router.book.facts, router.book.settings)
        val isUsuallyInTime = meter.profileOf(track.net)?.isInTime == true
        if (mode == TuneMode.SKEW) {
            val (skew, isTime) = ask(ConstraintKind.SKEW) ?: return copy(settings = settings.copy(isInTime = isUsuallyInTime))
            val changed = if (isTime) settings.copy(skewDelay = skew) else settings.copy(skew = skew)
            return copy(settings = changed.copy(isInTime = isTime))
        }
        return withLengths(track.net, ask(ConstraintKind.LENGTH), ask(ConstraintKind.CHAIN_LENGTH), isUsuallyInTime)
    }

    /** This with what rules ask of the [whole] net and of the chain it is in, or else its class of nets that are to be equally long. */
    private fun TuningPattern.withLengths(
        net: Int,
        whole: Pair<TuneTarget, Boolean>?,
        ofChain: Pair<TuneTarget, Boolean>?,
        isUsuallyInTime: Boolean,
    ): TuningPattern {
        val chain = ofChain?.takeIf { router.board.nets[net].chain.isNotEmpty() }
        val equal = if (whole == null && chain == null) equalTarget(net) else null
        if (equal != null) return copy(settings = settings.withTarget(equal))
        val isTime = (whole ?: chain)?.second ?: isUsuallyInTime
        val length = whole?.first ?: TuneTarget.OPEN
        val rest = chain?.first?.without(bridging(router.board.nets[net].chain, isTime)) ?: TuneTarget.OPEN
        return copy(
            settings = if (isTime) {
                settings.copy(delay = length, chainDelay = rest, isInTime = true)
            } else {
                settings.copy(length = length, chainLength = rest, isInTime = false)
            },
        )
    }

    /** What a net is to come to where its class asks for equal lengths, by the net. The others stay as they are during the edit. */
    private val equalTargets = HashMap<Int, EqualTarget?>()

    private fun equalTarget(net: Int): EqualTarget? = equalTargets.getOrPut(net) {
        router.book.equalTarget(listOfNotNull(net, if (pattern.mode == TuneMode.PAIR) partnerNet(net) else null))
    }

    /** What the parts between the nets of [chain] add to it: a length or a delay. */
    private fun bridging(chain: String, isTime: Boolean): Long {
        val facts = router.book.facts
        val added = ChainMeter(facts, RouteMeter(facts, router.book.settings)).bridging(chain)
        return (if (isTime) added.delay else added.total).toLong()
    }

    /** Ends the edit. The board has the pattern as it was laid out last, or none where that never worked. */
    fun board(): Board {
        val before = router.board
        val end = pattern.end
        if (path.isEmpty() || !router.isRouting) return before.edited { before.handles[generator.id]?.let(::remove) }
        router.fix(end, isLast = true)
        val after = router.commit()
        val turns = after.all<Track>().filter { track ->
            track.id !in before.handles && track.layer == pattern.layer &&
                path.any { it.isOnEdge(track.start, 1) && it.isOnEdge(track.end, 1) }
        }
        val whole = pattern.addTo(generator).copy(members = turns.map { it.id })
        return after.edited { after.handles[generator.id]?.let { set(it, whole) } ?: add(whole) }
    }
}

/** The board without the pattern of [generator]: its tracks are as straight as they were before. */
fun RuleBook.withoutPattern(generator: Generator, random: Random = Random.Default): Board =
    PatternEdit(this, generator, random).bare.let { bare -> bare.edited { bare.handles[generator.id]?.let(::remove) } }

/** The board with the pattern of [generator] and its tracks on [layer]. */
fun Board.withPatternOn(layer: Layer, generator: Generator): Board = edited {
    for (id in generator.members) {
        val handle = handles[id] ?: continue
        when (val track = items[handle]) {
            is TrackSegment -> set(handle, track.copy(layer = layer))
            is TrackArc -> set(handle, track.copy(layer = layer))
            else -> Unit
        }
    }
    handles[generator.id]?.let { set(it, generator.copy(layer = layer)) }
}
