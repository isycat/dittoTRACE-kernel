package dittotrace.routing

import dittotrace.board.lengths.RouteLength
import dittotrace.board.rules.TuningProfile
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.add
import dittotrace.geometry.arcIndex
import dittotrace.geometry.isArcSegment
import dittotrace.geometry.last
import dittotrace.geometry.nextShape
import dittotrace.geometry.simplify
import dittotrace.geometry.splitBetween
import dittotrace.geometry.squaredDistanceTo
import dittotrace.model.single
import kotlin.math.abs

/** What is made longer by tuning. */
enum class TuneMode {
    TRACK,

    /** Both tracks of a pair, next to each other. */
    PAIR,

    /** One track of a pair, to be as long as the other. */
    SKEW,
}

/** What tuning comes to. In [TuneMode.SKEW] it is by how much the track is longer than the other. */
class TuneResult(val length: Long, val delay: Long, val fit: Fit) {
    enum class Fit { TOO_SHORT, TUNED, TOO_LONG }
}

/** Makes a track or a pair longer by turns between where it is started and where the pointer is, until it has the length it is to have. */
class Tuner(private val board: World, private val meter: PathMeter, private val mode: TuneMode, var settings: MeanderSettings) :
    Placement {
    /** A track that is tuned: [line] of [path], all of which comes to [whole]. */
    private class Lane(val line: Line, val path: TunedPath, val whole: RouteLength, var shape: Polyline)

    private val base = board.branch()
    private var lanes: List<Lane> = emptyList()
    private var pair: DiffPair? = null
    private var profile: TuningProfile? = null
    private val room = Room()
    private var meanders = MeanderedLine(room, 0)
    private var fixed: World? = null

    /** What the track is to be compared with in [TuneMode.SKEW]. */
    private var partner = RouteLength()
    private var restOfChain: RouteLength? = null

    /** The length of the net that is not on the tuned way. */
    private var beside = 0L
    private var clearance = 0

    override var start = Point.ZERO
        private set
    override var end = Point.ZERO
        private set
    override var layer = 0
        private set
    override val world: World get() = fixed ?: base
    override val nets: List<Int> get() = lanes.map { it.line.net }
    override val traces: List<Line> get() = lanes.map { it.line.like(it.shape) }
    override val hasFixed: Boolean get() = fixed != null
    override fun result(): World? = fixed

    /** What the tuning comes to so far. */
    var result = TuneResult(0, 0, TuneResult.Fit.TOO_SHORT)
        private set

    /** The ways through the board that are measured, from pad to pad. */
    val ways: List<TunedPath> get() = lanes.map { it.path }

    /** The width of the tracks, and the gap of the pair or 0. */
    val form: PairForm get() = pair?.form ?: PairForm(lanes.first().line.width)

    /** Whether any turn has been made. */
    val hasTurns: Boolean get() = meanders.hasTurns

    override fun start(at: Point, item: RoutedItem?): Boolean {
        val piece = (item as? LinkedItem)?.takeIf { it.isOf(Kinds.TRACK) } ?: return false
        val lines = if (mode == TuneMode.TRACK) listOf(base.lineOf(piece)) else pairLines(piece)
        if (lines == null || !lines.all { it.isLinked }) return false
        profile = meter.profile(piece.net)
        val ways = lines.map { lane(it, it.links.first()) }
        val own = if (mode == TuneMode.SKEW) ways.filter { it.line.net == piece.net } else ways
        lanes = if (mode == TuneMode.SKEW) listOf(own.single().let { Lane(base.lineOf(piece), it.path, it.whole, it.shape) }) else own
        partner = (ways - own.toSet()).firstOrNull()?.whole ?: RouteLength()
        start = piece.nearestStart(at)
        end = start
        layer = piece.layers.start
        clearance = board.rules.limits(RoutingConstraint.CLEARANCE, lanes.first().line.loose(), null, layer)?.least ?: form.width
        restOfChain = meter.restOfChain(ways.map { it.line.net })
        if (restOfChain != null) beside = maxOf(0, meter.netLength(lanes.first().line.net).total.toLong() - length)
        for (lane in lanes) {
            lane.shape = lane.line.path.copy()
            base.takeOut(lane.line)
        }
        result = outcome(length, delay)
        return true
    }

    private fun pairLines(piece: LinkedItem): List<Line>? {
        val pair = base.pairOf(piece)?.takeIf { !it.isEmpty } ?: return null
        this.pair = pair
        return listOf(pair.positiveLine, pair.negativeLine)
    }

    private fun lane(line: Line, piece: LinkedItem): Lane {
        val path = base.tunedPath(piece)
        return Lane(line, path, meter.measure(path, profile), line.path)
    }

    private fun LinkedItem.nearestStart(at: Point): Point = when (this) {
        is RoutedSegment -> segment.nearestPoint(at)
        else -> if (anchor(0).squaredDistanceTo(at) <= anchor(1).squaredDistanceTo(at)) anchor(0) else anchor(1)
    }

    private val length: Long get() = lanes.maxOf { it.whole.total.toLong() }
    private val delay: Long get() = lanes.maxOf { it.whole.delay.toLong() }

    /** The length that the tuned way is to have. */
    private fun goal(): TuneTarget {
        if (mode == TuneMode.SKEW) {
            val skew = if (settings.isInTime) lengthFor(settings.skewDelay.moved(partner.delay.toLong())) else null
            return skew ?: settings.skew.moved(partner.total.toLong() - beside)
        }
        val rest = restOfChain
        if (settings.isInTime) {
            val chain = settings.chainDelay
            return lengthFor(if (chain.isOpen) settings.delay else chain.without(rest?.delay?.toLong() ?: 0))
        }
        val others = if (rest == null) 0 else rest.total.toLong() + beside
        return settings.length.within(settings.chainLength.without(others))
    }

    /** The length of the way that has the [wanted] delay. */
    private fun lengthFor(wanted: TuneTarget): TuneTarget {
        if (wanted.isOpen) return TuneTarget.OPEN
        fun of(delay: Long) = meter.lengthForDelay(delay, layer, profile) ?: 0
        val missing = wanted.wanted - delay
        val best = length + if (missing > 0) of(missing) else -of(-missing)
        return TuneTarget(best - of(wanted.wanted - wanted.least), best, best + of(wanted.most - wanted.wanted))
    }

    private fun outcome(length: Long, delay: Long): TuneResult {
        val goal = goal()
        val fit = when {
            length > goal.most -> TuneResult.Fit.TOO_LONG
            length < goal.least -> TuneResult.Fit.TOO_SHORT
            else -> TuneResult.Fit.TUNED
        }
        return TuneResult(length - partner.total.toLong(), delay - partner.delay.toLong(), fit)
    }

    override fun move(to: Point, end: RoutedItem?): Boolean {
        if (to == start) return false
        this.end = to
        val parts = lanes.map { it.line.path.splitBetween(start, to) }
        if (mode == TuneMode.PAIR) {
            for (part in parts) part.between.simplify(0)
            if (!layPair(to, parts.map { it.between })) return leaveAsIs()
        } else {
            meanders = MeanderedLine(room, form.width)
            layTrack(to, parts.single().between)
        }
        val goal = goal()
        if (length > goal.most) {
            meanders = MeanderedLine(room, 0)
            leaveAsIs()
            return true
        }
        meanders.tune(goal.wanted - length)
        val tuned = lanes.indices.map { meanders.path(it == 1) }
        val measured = lanes.mapIndexed { i, lane ->
            val before = meter.measure(parts[i].between, layer, profile)
            val after = meter.measure(tuned[i], layer, profile)
            lane.whole.total - before.total + after.total to lane.whole.delay - before.delay + after.delay
        }
        result = outcome(measured.maxOf { it.first }.toLong(), measured.maxOf { it.second }.toLong())
        lanes.forEachIndexed { i, lane -> lane.shape = joined(parts[i].before, tuned[i], parts[i].after) }
        return true
    }

    private fun leaveAsIs(): Boolean {
        for (lane in lanes) lane.shape = lane.line.path.copy()
        result = outcome(length, delay)
        return false
    }

    private fun joined(before: Polyline, tuned: Polyline, after: Polyline): Polyline {
        val path = Polyline()
        for (part in listOf(before, tuned, after)) {
            if (settings.keepsEnds) part.simplify(0)
            path.add(part)
        }
        if (!settings.keepsEnds) path.simplify(0)
        return path
    }

    /** Whether the first turn on [side] is mirrored, for a pointer at [to]. */
    private fun isMirrored(side: Segment, to: Point): Boolean = when (settings.firstSide) {
        MeanderSettings.Side.LEFT -> true
        MeanderSettings.Side.POINTER -> side.side(to) < 0
        MeanderSettings.Side.RIGHT -> false
    }

    private fun layTrack(to: Point, path: Polyline) {
        var i = 0
        while (i in 0 until path.segmentCount) {
            if (path.isArcSegment(i)) {
                meanders.keep(Polyline().also { it.add(path.arcs[path.arcIndex(i)]) })
                i = path.nextShape(i)
                continue
            }
            val side = path.segment(i++)
            meanders.meander(side, isMirrored(side, to))
        }
    }

    /** Whether there is a place where the tracks run next to each other. */
    private fun layPair(to: Point, paths: List<Polyline>): Boolean {
        if (paths.any { it.isEmpty() }) return false
        val part = checkNotNull(pair).copy().also { it.setPaths(paths[0], paths[1]) }
        val coupled = part.coupledSides()
        if (coupled.isEmpty()) return false
        val first = coupled[0].positive.part
        val isTurned = first.side((first.a + coupled[0].negative.part.a) / 2) > 0
        val offset = part.form.pitch / 2
        meanders = MeanderedLine(room, part.form.width, isDual = true, offset = if (isTurned) -offset else offset)
        val corners = PairCorners(meanders, paths[0], paths[1])
        for (sides in coupled) {
            val one = sides.positive.part
            val other = sides.negative.part
            val middle = Segment((one.a + other.a) / 2, (one.b + other.b) / 2)
            corners.addUpTo(sides.positive.index, sides.negative.index)
            meanders.meander(middle, isMirrored(middle, to))
        }
        corners.addUpTo(paths[0].lastIndex, paths[1].lastIndex)
        meanders.addCorner(paths[0].last(), paths[1].last())
        return true
    }

    private inner class Room : MeanderHost {
        override var settings: MeanderSettings
            get() = this@Tuner.settings
            set(value) {
                this@Tuner.settings = value
            }
        override val clearance: Int get() = this@Tuner.clearance

        override fun fits(shape: MeanderShape): Boolean {
            val isClear = lanes.indices.none { base.firstObstacle(lanes[it].line.like(shape.paths[it])) != null }
            val reach = if (mode == TuneMode.PAIR) PAIR_REACH * shape.width else shape.width + settings.spacing
            return isClear && meanders.hasRoomFor(shape, reach)
        }
    }

    override fun fix(at: Point, end: RoutedItem?, isLast: Boolean): Boolean {
        fixed = base.branch().also { for (trace in traces) it.add(trace) }
        return true
    }

    private companion object {
        /** How far the turns of a pair stay from each other, in widths of a track. */
        const val PAIR_REACH = 4
    }
}

private fun TuneTarget.moved(by: Long) = TuneTarget(least + by, wanted + by, most + by)
