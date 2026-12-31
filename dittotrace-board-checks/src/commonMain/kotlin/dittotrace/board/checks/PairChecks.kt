package dittotrace.board.checks

import dittotrace.board.Generator
import dittotrace.board.Nets
import dittotrace.board.Track
import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.length
import dittotrace.board.rules.BoardCheck
import dittotrace.board.rules.ConstraintKind
import dittotrace.board.rules.Judge
import dittotrace.board.rules.Rule
import dittotrace.board.rules.canChangeOthers
import dittotrace.board.rules.isPositive
import dittotrace.board.rules.partner
import dittotrace.board.view.PadItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.TrackItem
import dittotrace.board.view.ViaItem
import dittotrace.board.view.ZoneItem
import dittotrace.drawing.covers
import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Box
import dittotrace.geometry.BoxTree
import dittotrace.geometry.Contact
import dittotrace.geometry.Point
import dittotrace.geometry.RealPoint
import dittotrace.geometry.Segment
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.collides
import dittotrace.geometry.cos
import dittotrace.geometry.lineCrossing
import dittotrace.geometry.lineProjection
import dittotrace.geometry.nearestPoints
import dittotrace.geometry.position
import dittotrace.geometry.rounded
import dittotrace.geometry.sin
import dittotrace.geometry.toReal
import dittotrace.maths.rescale
import dittotrace.model.Uuid
import dittotrace.work.mapInParallel
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Two tracks of a pair that run beside each other with nothing between them. [hasGapRule] says whether rules ask how far apart. */
internal class Coupled(val positive: TrackItem, val negative: TrackItem, val length: Int, val gap: Int, val hasGapRule: Boolean)

/** The tracks of the two nets of a pair that rules ask about, and where these run beside each other. */
internal class NetPair(val positive: Int, val negative: Int, val tracks: List<PlacedItem>, val coupled: List<Coupled>) {
    val box: Box = tracks.fold(Box.EMPTY) { box, track -> box.merged(track.box) }
}

/** All pairs of nets on a board that rules ask about. */
internal class NetPairs private constructor(val all: List<NetPair>) {
    companion object {
        val KINDS = listOf(ConstraintKind.PAIR_GAP, ConstraintKind.PAIR_UNCOUPLED)

        /** The least angle that two arcs run beside each other for, in degrees. */
        private const val LEAST_ANGLE = 0.001

        /** Of arcs whose radii differ by more than this part of the greater one, none runs beside the other. */
        private const val MOST_DIFFERENCE = 0.5

        fun of(scope: CheckScope, older: CheckScope?): NetPairs {
            if (KINDS.none(scope.book::has)) return NetPairs(emptyList())
            val tracks = HashMap<Int, ArrayList<PlacedItem>>()
            scope.view.forEach {
                if ((it is TrackItem || it is ViaItem) &&
                    it.net != Nets.NONE
                ) {
                    tracks.getOrPut(it.net) { ArrayList() } += it
                }
            }
            val pairs = tracks.keys.mapNotNull { net ->
                val partner = scope.facts.partner(net) ?: return@mapNotNull null
                if (scope.facts.isPositive(net)) net to partner else partner to net
            }.distinct().sortedWith(compareBy({ it.first }, { it.second }))
            val tuned = tunedItems(scope)
            val kept = if (older == null ||
                KINDS.any { scope.book.canChangeOthers(it, scope.changed) }
            ) {
                emptyMap()
            } else {
                keptPairs(scope, older)
            }
            return NetPairs(
                mapInParallel(pairs.size, { Finder(scope, tuned) }) { finder, i ->
                    val (positive, negative) = pairs[i]
                    kept[pairs[i]] ?: finder.pair(positive, negative, tracks[positive].orEmpty(), tracks[negative].orEmpty())
                },
            )
        }

        /** The pairs that nothing has changed at since [older]. */
        private fun keptPairs(scope: CheckScope, older: CheckScope): Map<Pair<Int, Int>, NetPair> {
            val nets = HashSet<Int>()
            val boxes = ArrayList<Box>()
            scope.view.changesSince(older.view) { _, before, after ->
                for (state in listOfNotNull(before, after)) {
                    nets += state.net
                    boxes += state.box
                }
            }
            if (tunedItems(scope) != tunedItems(older)) return emptyMap()
            val tree = BoxTree.of(boxes)
            return older.pairs.all.filter { it.positive !in nets && it.negative !in nets && !tree.any(it.box) { true } }
                .associateBy { it.positive to it.negative }
        }

        /** What is in patterns that make tracks longer, where the two of a pair are meant to run apart. */
        private fun tunedItems(scope: CheckScope): Set<Uuid> =
            scope.board.all<Generator>().filter { it.type == Generator.TUNING_PATTERN }.flatMapTo(HashSet()) { it.members }
    }

    private class Finder(private val scope: CheckScope, private val tuned: Set<Uuid>) {
        private val judge = Judge(scope.book)
        private val gapped = HashSet<PlacedItem>()

        fun pair(positive: Int, negative: Int, ofPositive: List<PlacedItem>, ofNegative: List<PlacedItem>): NetPair {
            gapped.clear()
            val (firsts, seconds) = listOf(ofPositive, ofNegative).map { all -> all.filter(::isWanted).sortedBy { it.item.id } }
            val coupled = ArrayList<Coupled>()
            for (first in firsts) {
                if (first !is TrackItem) continue
                for (second in seconds) {
                    if (second is TrackItem && first.item.layer == second.item.layer) couple(first, second)?.let(coupled::add)
                }
            }
            return NetPair(positive, negative, firsts + seconds, coupled)
        }

        /** Whether a rule asks about [track]. One that only holds for two tracks together does not. */
        private fun isWanted(track: PlacedItem): Boolean {
            if (track.item.id in tuned) return false
            val (gap, uncoupled) = KINDS.map { judge.verdict(it, track, null, track.mainLayer) }.map { !it.isEmpty && !it.isIgnored }
            if (gap) gapped += track
            return gap || uncoupled
        }

        private fun coupled(first: TrackItem, second: TrackItem, length: Int, squaredDistance: Long): Coupled {
            val gap = sqrt(squaredDistance.toDouble()).toInt() - (first.item.width + second.item.width) / 2
            return Coupled(first, second, length, gap, first in gapped && second in gapped)
        }

        private fun couple(first: TrackItem, second: TrackItem): Coupled? {
            val a = first.item
            val b = second.item
            return when {
                a is TrackSegment && b is TrackSegment -> coupleSegments(first, second)
                a is TrackArc && b is TrackArc -> coupleArcs(first, second, Arc(a.start, a.mid, a.end, 0), Arc(b.start, b.mid, b.end, 0))
                else -> null
            }
        }

        private fun coupleSegments(first: TrackItem, second: TrackItem): Coupled? {
            val a = first.item.line
            val b = second.item.line
            if (a.isShort || b.isShort || a.lineCrossing(b) != null) return null
            val from = a.position(b.a).let { minOf(it, a.position(b.b)) }.coerceAtLeast(0)
            val to = a.position(b.b).let { maxOf(it, a.position(b.a)) }.coerceAtMost(a.position(a.b))
            if (to <= from) return null
            val beside = Segment(a.along(from), a.along(to))
            val other = Segment(b.lineProjection(beside.a), b.lineProjection(beside.b))
            val near = beside.nearestPoints(other)
            val ends = listOf(other.a, other.b, beside.a, beside.b)
            val isBlocked = isBlocked(first, second, Segment(near.second, near.first)) { item -> ends.any { item.covers(it) } }
            return if (isBlocked) null else coupled(first, second, other.length, near.squaredDistance)
        }

        /** The line of a segment, the same whichever end it starts at. Where ends are equally near, the first counts. */
        private val Track.line: Segment get() = if (start < end) Segment(start, end) else Segment(end, start)

        private val Segment.isShort: Boolean get() = (b - a).squaredLength <= 2

        /** The point on the line at a [position] in the sense of [Segment.position]. */
        private fun Segment.along(position: Long): Point {
            val whole = (b - a).squaredLength
            val way = b - a
            return Point(a.x + rescale(way.x.toLong(), position, whole).toInt(), a.y + rescale(way.y.toLong(), position, whole).toInt())
        }

        private fun coupleArcs(first: TrackItem, second: TrackItem, a: Arc, b: Arc): Coupled? {
            val (from, sweep) = (if (areBeside(a, b, first.item.width)) sharedTurn(a, b) else null) ?: return null
            val beside = a.part(from, sweep)
            val other = b.part(from, sweep)
            if (beside.length < 1 || other.length < 1) return null
            val near = beside.nearestPoints(other) ?: return null
            val isBlocked = isBlocked(first, second, Segment(other.mid, beside.mid)) {
                (it is TrackItem || it is ViaItem) && (it.net == first.net || it.net == second.net)
            }
            return if (isBlocked) null else coupled(first, second, other.length.toInt(), near.squaredDistance)
        }

        /** Whether the two turn about the same place, but for less than the [width] of a track, and as widely. */
        private fun areBeside(a: Arc, b: Arc, width: Int): Boolean {
            val apart = (a.center - b.center).squaredLength
            val most = MOST_DIFFERENCE * max(a.radius, b.radius)
            return abs(a.radius - b.radius) <= most && apart <= most * most && apart < width.toLong() * width && a.length > 2 &&
                b.length > 2
        }

        /** Where what both turn through starts, and how far it goes on, in degrees. */
        private fun sharedTurn(a: Arc, b: Arc): Pair<Double, Double>? {
            val start = a.startAngle.degrees + min(0.0, a.sweep.degrees)
            val otherStart = b.startAngle.degrees + min(0.0, b.sweep.degrees)
            val offset = (otherStart - start).let { it - FULL * floor(it / FULL + HALF) }
            val begin = max(0.0, offset)
            val sweep = min(abs(a.sweep.degrees), offset + abs(b.sweep.degrees)) - begin
            return if (sweep <= LEAST_ANGLE) null else start + begin to sweep
        }

        private fun Arc.part(from: Double, sweep: Double): Arc {
            val angle = Angle(from)
            val start = (center.toReal() + RealPoint(angle.cos(), angle.sin()) * radius).rounded()
            return Arc.about(center, start, Angle(sweep), 0)
        }

        /** Whether there is copper on the way between two tracks other than what belongs to these. */
        private inline fun isBlocked(
            first: TrackItem,
            second: TrackItem,
            way: Segment,
            crossinline isOwn: (PlacedItem) -> Boolean,
        ): Boolean {
            val layer = first.item.layer
            val shape = ThickSegment(way, 0)
            val contact = Contact()
            var isBlocked = false
            scope.view.forEach(layer, shape.box) { item ->
                val counts = !isBlocked && item !== first && item !== second && item !is ZoneItem && item.isDrawn
                if (counts && scope.shape(item, layer)?.collides(shape, 0, contact) == true) {
                    val isPart = if (item is PadItem) item.isLeftBy(first) || item.isLeftBy(second) else isOwn(item)
                    if (!isPart) isBlocked = true
                }
            }
            return isBlocked
        }

        private fun PadItem.isLeftBy(track: TrackItem): Boolean = covers(track.item.start) != covers(track.item.end)
    }
}

private const val FULL = 360.0
private const val HALF = 0.5

/** How far apart the two tracks of a pair run, and how much of them does not run beside the other. */
internal object PairCheck : BoardWideCheck() {
    override val finds = listOf(BoardCheck.PAIR_GAP, BoardCheck.PAIR_UNCOUPLED)

    override val kinds = NetPairs.KINDS

    override fun isNeeded(scope: CheckScope): Boolean = kinds.any(scope.book::has)

    override fun isTouchedBy(item: PlacedItem): Boolean = item !is ZoneItem

    override fun check(desk: Desk) {
        for (pair in desk.scope.pairs.all) {
            val isFar = BooleanArray(pair.coupled.size) { checkGap(pair.coupled[it], desk) }
            checkUncoupled(pair, isFar, desk)
        }
    }

    /** Whether the two are not as far apart as rules ask. */
    private fun checkGap(coupled: Coupled, desk: Desk): Boolean {
        if (!coupled.hasGapRule) return false
        val layer = coupled.positive.item.layer
        // Asked about one track, rules tell what is wanted of pairs. Asked about both, they also tell what is wanted of any two items.
        val ofOne = desk.verdict(ConstraintKind.PAIR_GAP, coupled.positive, null, layer)
        val isNear = ofOne.hasLeast && coupled.gap < ofOne.least - Desk.EPSILON
        val isFar = ofOne.hasMost && ofOne.most >= 0 && coupled.gap > ofOne.most + Desk.EPSILON
        if (!isNear && !isFar) return false
        val verdict = desk.verdict(ConstraintKind.PAIR_GAP, coupled.positive, coupled.negative, layer)
        val isSilent = verdict.isEmpty || (isNear && !verdict.hasLeast) || (isFar && !verdict.hasMost)
        if (isSilent) return true
        val rule = if (isNear) verdict.leastRule else verdict.mostRule
        val detail = if (isNear) {
            verdict.broken("minimum gap", verdict.least, coupled.gap, rule)
        } else {
            verdict.broken("maximum gap", verdict.most, coupled.gap, rule)
        }
        val place = Place(coupled.negative.item.middle)
        desk.report(BoardCheck.PAIR_GAP, listOf(coupled.positive, coupled.negative), place, layer, detail, rule)
        return true
    }

    private val Track.middle: Point get() = if (this is TrackArc) mid else Segment(start, end).center

    private fun checkUncoupled(pair: NetPair, isFar: BooleanArray, desk: Desk) {
        val sets = LinkedHashMap<Rule, ArrayList<PlacedItem>>()
        for (track in pair.tracks) {
            val verdict = desk.verdict(ConstraintKind.PAIR_UNCOUPLED, track, null, track.mainLayer)
            if (!verdict.isIgnored && verdict.hasMost && verdict.most >= 0) verdict.rule?.let { sets.getOrPut(it) { ArrayList() } += track }
        }
        for ((rule, tracks) in sets) {
            val verdict = desk.verdict(ConstraintKind.PAIR_UNCOUPLED, tracks.first(), null, tracks.first().mainLayer)
            val lengths = intArrayOf(pair.positive, pair.negative).map { net ->
                tracks.sumOf { if (it.net == net) (it as? TrackItem)?.item?.length ?: 0.0 else 0.0 }
            }
            val own = tracks.toSet()
            val coupled = pair.coupled.filterIndexed { i, two ->
                !isFar[i] && two.positive in own && two.negative in own
            }.sumOf { it.length }
            val uncoupled = lengths.max().toInt() - coupled
            if (uncoupled <= verdict.most) continue
            val first = tracks.find { it.net == pair.negative } ?: tracks.first()
            val detail = verdict.broken("maximum uncoupled length", verdict.most, uncoupled, rule)
            desk.report(BoardCheck.PAIR_UNCOUPLED, tracks, Place(first.place), first.mainLayer, detail, rule)
        }
    }
}
