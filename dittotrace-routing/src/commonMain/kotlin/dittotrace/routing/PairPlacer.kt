package dittotrace.routing

import dittotrace.geometry.Corner
import dittotrace.geometry.Direction
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.distanceTo
import dittotrace.geometry.last
import dittotrace.geometry.lineProjection
import dittotrace.geometry.remove
import dittotrace.geometry.simplify
import kotlin.math.abs

/** Routes both tracks of a differential pair together. */
class PairPlacer(private val board: World, private var settings: RoutingSettings, private var sizes: RouteSizes) : Placement {
    /** What is needed to take a fix back. */
    private class Stage(val fixed: World, val begin: PairEnds, val last: PairEnds?, val isDiagonal: Boolean, val layer: Int, val at: Point)

    private val rules = board.rules

    /** The board with all that was fixed. */
    private var fixed = board
    private var shove = Shove(board, settings)
    private var current = board
    private var last: World? = null
    private val stages = ArrayList<Stage>()

    /** What the part of the route that is under way starts at. */
    private var begin = PairEnds(null, null, Point.ZERO, Point.ZERO)

    /** What the last part ended at. */
    private var ending: PairEnds? = null
    private var target: PairEnds? = null
    private var trace = DiffPair()
    private var hasTrace = false
    private var endItem: RoutedItem? = null
    private var isFit = false
    private var isIdle = true
    private var isChained = false

    /** Whether the next part starts with a diagonal, and whether this one does. */
    private var startsDiagonal = settings.startsDiagonal
    private var isDiagonal = startsDiagonal
    private var positiveNet = NoNet.NEVER
    private var negativeNet = NoNet.NEVER

    /** Whether the first item is not of this pair. */
    private val isOther = { item: RoutedItem, _: RoutedItem -> item.net != positiveNet && item.net != negativeNet }

    override var start: Point = Point.ZERO
        private set
    override var end: Point = Point.ZERO
        private set
    override var layer: Int = 0
        private set
    override var placesVia: Boolean = false
    override val hasFixed: Boolean get() = stages.isNotEmpty()
    override val nets: List<Int> get() = listOf(positiveNet, negativeNet)
    override val world: World get() = last ?: current
    override val traces: List<Line> get() = listOf(trace.positiveLine, trace.negativeLine)

    override fun result(): World? = if (hasFixed) fixed else null

    override fun start(at: Point, item: RoutedItem?): Boolean {
        val ends = board.pairEnds(item ?: return false, at) ?: return false
        begin = ends
        positiveNet = checkNotNull(ends.positive).net
        negativeNet = checkNotNull(ends.negative).net
        start = at
        end = at
        trace = newTrace()
        begin()
        return true
    }

    private fun newTrace() = DiffPair().also {
        it.positiveNet = positiveNet
        it.negativeNet = negativeNet
        it.layers = LayerRange.of(layer)
    }

    private fun begin() {
        isIdle = false
        endItem = null
        isDiagonal = startsDiagonal
        val root = fixed.branch()
        if (begin.isMidway) {
            begin.positive?.let { root.split(it, begin.positiveAt) }
            begin.negative?.let { root.split(it, begin.negativeAt) }
        }
        last = null
        current = root
        shove = Shove(root, settings).also { it.filter = isOther }
    }

    override fun move(to: Point, end: RoutedItem?): Boolean {
        endItem = end
        isFit = false
        val isDone = route(to)
        val latest = current.branch()
        last = latest
        this.end = to
        val target = target
        val first = trace.positiveLine
        val second = trace.negativeLine
        if (target?.positive != null && target.negative != null && !trace.isEmpty) {
            if (target.negative.net == negativeNet) latest.split(target.negative, second.path.last())
            if (target.positive.net == positiveNet) latest.split(target.positive, first.path.last())
            if (settings.removesLoops) {
                latest.removeLoops(first)
                latest.removeLoops(second)
            }
        }
        return isDone
    }

    override fun fix(at: Point, end: RoutedItem?, isLast: Boolean): Boolean {
        if ((!isFit && !settings.allowsViolations) || trace.isEmpty) return false
        val latest = last ?: return false
        stages += Stage(fixed, begin, ending, isDiagonal, layer, start)
        if (trace.positive.segmentCount > 1) {
            val side = trace.positive.segment(trace.positive.segmentCount - 2)
            startsDiagonal = Direction.of(side)?.isDiagonal != true
        }
        val isComplete = target != null || isLast
        isChained = !trace.hasVias && !isComplete
        if (isChained && !settings.fixesAllSegments) dropLastSides()
        val ends = put(trace, latest)
        ending = ends
        fixed = latest
        trace = newTrace()
        hasTrace = false
        placesVia = false
        start = (ends.positiveAt + ends.negativeAt) / 2
        if (isComplete) {
            isIdle = true
            return true
        }
        begin = ends
        begin()
        return false
    }

    private fun dropLastSides() {
        val paths = listOf(trace.positive, trace.negative)
        if (paths.any { it.segmentCount < 2 }) return
        val (first, second) = paths.map { path -> path.copy().also { it.remove(it.lastIndex, it.lastIndex) } }
        trace.setPaths(first, second)
    }

    override fun undo(): Point? {
        val stage = stages.removeLastOrNull() ?: return null
        val was = start
        fixed = stage.fixed
        begin = stage.begin
        ending = stage.last
        startsDiagonal = stage.isDiagonal
        layer = stage.layer
        start = stage.at
        trace = newTrace()
        hasTrace = false
        target = null
        placesVia = false
        begin()
        return was
    }

    override fun switchLayer(layer: Int): Boolean {
        if (isIdle) {
            this.layer = layer
            return true
        }
        val ends = ending ?: begin
        if (isChained || ends.positive?.leadsTo(layer) == false) return false
        this.layer = layer
        begin = ends
        begin()
        move(end, null)
        return true
    }

    override fun change(settings: RoutingSettings) {
        val isOther = settings.mode != this.settings.mode
        this.settings = settings
        shove.settings = settings
        if (isIdle || !isOther) return
        val item = endItem
        val isUnderWay = hasTrace
        val isVia = placesVia
        begin()
        placesVia = isVia
        if (isUnderWay) move(end, item)
    }

    override fun flipPosture() {
        isDiagonal = !isDiagonal
        if (!isIdle) move(end, null)
    }

    override fun resize(sizes: RouteSizes) {
        val width = this.sizes.pairWidth
        this.sizes = if (!isIdle && hasFixed && !sizes.isTrackWidthChosen) sizes.copy(pairWidth = width) else sizes
        if (isIdle) return
        trace.form = form(0)
        if (trace.hasVias) trace.resizeVias(sizes.via.diameters.first(), sizes.via.drill)
    }

    // The way of both tracks where nothing is in between.

    private fun form(leastClearance: Int) =
        PairForm(sizes.pairWidth, sizes.pairGap, sizes.neededPairViaGap, sizes.via.diameters.first(), leastClearance)

    private fun clearanceIn(ends: PairEnds): Int =
        if (ends.positive == null || ends.negative == null) 0 else rules.clearance(ends.positive, ends.negative, isLenient = false)

    /** Finds the best way from where the pair starts to [to], as if there was nothing else. Whether there is one. */
    private fun lead(to: Point): Boolean {
        val from = ending ?: begin.also { ending = it }
        var clearance = maxOf(0, clearanceIn(from))
        val entries = PairGates(form(clearance)).also { it.addFrom(from, isDiagonal) }
        val goal = endItem?.let { current.pairEnds(it, to) }
        val ends = goal?.takeIf { !placesVia || it.positiveDirection != it.negativeDirection }
        val targets: PairGates
        if (ends != null) {
            clearance = maxOf(clearance, clearanceIn(ends))
            targets = PairGates(form(clearance)).also { it.addFrom(ends, isDiagonal) }
        } else {
            val middle = goal?.let { (it.negativeAt + it.positiveAt) / 2 }
            val free = freePlace(middle ?: to) ?: return false
            targets = PairGates(form(clearance), fitsVias = placesVia)
            targets.addAround(if (middle == null) straightAhead(from, free) else free)
        }
        target = ends
        trace.form = form(0)
        trace.layers = LayerRange.of(layer)
        val gaps = GapRange(sizes.pairGap - GAP_SLACK, sizes.pairGap, sizes.pairGap + GAP_SLACK)
        val fitted = form(clearance).copy(gaps = gaps)
        val best = bestOf(PairGates.fits(entries, targets, placesVia, fitted)) ?: return hasTrace
        hasTrace = true
        trace.setPaths(best.positive, best.negative)
        trace.form = fitted
        if (placesVia) {
            trace.appendVias(viaAt(trace.positive.last(), positiveNet), viaAt(trace.negative.last(), negativeNet))
        } else {
            trace.removeVias()
        }
        return true
    }

    /** [p] on the line straight ahead of [from], where it is close to it. */
    private fun straightAhead(from: PairEnds, p: Point): Point {
        val (middle, way) = from.orientation(p) ?: return p
        val ahead = Segment(middle, middle + way).lineProjection(p)
        return if ((ahead - p).length > (sizes.pairGap + sizes.pairWidth) / 2) p else ahead
    }

    private fun bestOf(fits: List<PairFit>): PairFit? {
        val first = begin.positiveDirection
        val second = begin.negativeDirection
        fun goesOnWell(way: Direction, path: Polyline) = path.segmentCount > 0 &&
            Direction.of(path.segment(0))?.let(way::cornerWith).let { it == Corner.OBTUSE || it == Corner.STRAIGHT }
        val smooth = if (first == null || second == null) {
            fits
        } else {
            fits.filter { goesOnWell(first, it.positive) && goesOnWell(second, it.negative) }
        }
        val (diagonal, straight) = listOf(true, false).map { way -> smooth.ifEmpty { fits }.filter { it.isDiagonal == way }.best() }
        if (straight == null || diagonal == null) return straight ?: diagonal
        return when {
            straight.coupledShare > SWITCH_RATIO * diagonal.coupledShare -> straight
            diagonal.coupledShare > SWITCH_RATIO * straight.coupledShare -> diagonal
            else -> if (isDiagonal) diagonal else straight
        }
    }

    private fun List<PairFit>.best(): PairFit? {
        var best: PairFit? = null
        for (fit in this) {
            val isBetter = if (best == null) {
                fit.score >= LEAST_SCORE
            } else {
                fit.score >= best.score || (fit.coupledShare > best.coupledShare * 5.0 && best.coupledShare < 0.2)
            }
            if (isBetter) best = fit
        }
        return best
    }

    private fun viaAt(at: Point, net: Int) = RoutedVia(at, sizes.via, net)

    /** A place near [to] where both tracks have room, or null where there is none. */
    private fun freePlace(to: Point): Point? {
        if (settings.mode == RouteMode.MARK_OBSTACLES) return to
        val size = if (placesVia) {
            sizes.neededPairViaGap + 2 * sizes.via.diameters.first()
        } else {
            sizes.pairGap + 2 * sizes.pairWidth
        }
        val layers = if (placesVia) sizes.via.layers else LayerRange.of(layer)
        var head = RoutedVia(to, ViaForm(listOf(size), sizes.via.drill, layers), NoNet.LOOSE)
        val kinds = if (settings.mode == RouteMode.WALK_AROUND) Kinds.ANY else Kinds.SOLID
        val search = ObstacleSearch(kinds, limit = 1, filter = isOther)
        val seen = HashSet<RoutedItem>()
        var push = Point.ZERO
        repeat(FREE_PLACE_STEPS) {
            val item = current.firstObstacle(head, search)?.item
            if (item == null || !seen.add(item)) return to + push
            val clearance = rules.clearance(item, trace.positiveLine, isLenient = false)
            val pushes = head.shapeLayersWith(item).mapNotNull { on ->
                item.shape(on)?.let { pushOut(head.shape(on).circle, it, clearance) }
            }
            if (pushes.isEmpty()) return to + push
            push = (pushes + push).maxBy { it.squaredLength }
            head = head.with(at = head.at + push)
        }
        return null
    }

    // The way through what is on the board.

    private fun route(to: Point): Boolean {
        if (settings.mode == RouteMode.SHOVE) current = shove.current
        if (!lead(to)) return false
        isFit = when (settings.mode) {
            RouteMode.MARK_OBSTACLES -> isClear(trace.positiveLine, Kinds.ANY) && isClear(trace.negativeLine, Kinds.ANY)
            RouteMode.WALK_AROUND -> goAround(Kinds.ANY)
            RouteMode.SHOVE -> goAround(Kinds.SOLID) && shoveOthers()
        }
        return isFit
    }

    private fun put(pair: DiffPair, latest: World): PairEnds {
        val first = pair.positiveLine
        val second = pair.negativeLine
        for (via in listOfNotNull(first.via, second.via)) latest.add(via.with(lineage = Lineage()))
        latest.add(first)
        latest.add(second)
        pair.setLines(first, second)
        return pair.ends()
    }

    private fun isClear(line: Line, kinds: Int): Boolean =
        current.firstObstacle(line, ObstacleSearch(kinds, limit = 1, filter = isOther)) == null

    private fun shoveOthers(): Boolean {
        shove.clearHeads()
        val lines = listOf(trace.positiveLine, trace.negativeLine).map { it.loose() }
        for (line in lines) shove.add(line)
        val isDone = shove.run()
        current = shove.current
        if (!isDone) return false
        val (first, second) = lines.mapIndexed { i, line -> (if (shove.isChanged(i)) shove.line(i) else null) ?: line }
        trace.setPaths(first.path, second.path)
        return current.firstObstacle(first) == null && current.firstObstacle(second) == null
    }

    /** Leads the pair around things of [kinds], with the track first for which that is the better way. */
    private fun goAround(kinds: Int): Boolean {
        val best = listOf(false, true).mapNotNull { goAround(kinds, it) }
            .minByOrNull { 1 + it.coupledLength() + abs(it.skew.toDouble()) * SKEW_WEIGHT } ?: return false
        trace.setPaths(best.positive, best.negative)
        PairOptimizer(current).optimize(trace)
        return true
    }

    private fun goAround(kinds: Int, startsWithPositive: Boolean): DiffPair? {
        val walkaround = Walkaround(current, settings.walkaroundSteps)
        walkaround.kinds = kinds
        walkaround.filter = isOther
        val pair = trace.copy()
        var isPositive = startsWithPositive
        repeat(AROUND_STEPS) {
            val isOneClear = isClear(pair.line(isPositive), kinds)
            if (isOneClear) isPositive = !isPositive
            val isDone = isOneClear && isClear(pair.line(isPositive), kinds)
            if (!isDone && !leadAround(pair, isPositive, walkaround)) return null
            if (isDone || isClear(pair.line(!isPositive), kinds)) return pair
            isPositive = !isPositive
        }
        return null
    }

    private fun DiffPair.line(isPositive: Boolean): Line = if (isPositive) positiveLine else negativeLine

    /** Leads one track of [pair] around what is in its way, and the other beside it. Whether there is a way. */
    private fun leadAround(pair: DiffPair, isPositive: Boolean, walkaround: Walkaround): Boolean {
        val walk = walkaround.route(pair.line(isPositive), listOf(Walkaround.Way.SHORTEST)).getValue(Walkaround.Way.SHORTEST)
        if (walk.state != Walkaround.State.DONE) return false
        val shover = LineShover(current) { _, _ -> trace.form.gap - 2 * HULL_MARGIN }
        val beside = shover.aside(walk.line, pair.line(!isPositive)) ?: return false
        val path = walk.line.path.copy().also { it.simplify() }
        val other = beside.path.copy().also { it.simplify() }
        if (isPositive) pair.setPaths(path, other) else pair.setPaths(other, path)
        return true
    }

    private companion object {
        const val GAP_SLACK = 1000
        const val SWITCH_RATIO = 10.0
        const val LEAST_SCORE = -100
        const val FREE_PLACE_STEPS = 40
        const val AROUND_STEPS = 2
        const val SKEW_WEIGHT = 3.0
    }
}

/** What a pair can start or end at that is next to [at] on [item]: two pads, vias or ends of tracks, or places along two tracks. */
internal fun World.pairEnds(item: RoutedItem, at: Point): PairEnds? {
    val nets = rules.pairOf(item) ?: return null
    return looseEnds(item, at, nets) ?: (item as? RoutedSegment)?.let { pairOf(it)?.endsNear(it, at)?.copy(isMidway = true) }
}

private fun World.looseEnds(item: RoutedItem, at: Point, nets: NetPair): PairEnds? {
    val own = looseEnd(item) ?: return null
    val reach = if (item is LinkedItem && item.isOf(Kinds.TRACK)) item.width / 2 else FARTHEST_PAD
    if (own.distanceTo(at) > reach) return null
    val isPositive = item.net == nets.positive
    val isHole = item.isOf(Kinds.SOLID or Kinds.VIA)
    return itemsOfNet(if (isPositive) nets.negative else nets.positive, item.kind)
        .filter { !isHole || it.layers == item.layers }
        .mapNotNull { other -> looseEnd(other)?.let { other to it } }
        .minByOrNull { (_, place) -> place.distanceTo(own) }
        ?.let { (other, place) -> if (isPositive) PairEnds(item, other, own, place) else PairEnds(other, item, place, own) }
}

/** Where a pair can go on from [item]: at a pad or via, or the end of a track where nothing else is. */
private fun World.looseEnd(item: RoutedItem): Point? = when {
    item.isOf(Kinds.VIA or Kinds.SOLID) -> item.anchor(0)
    item.isOf(Kinds.TRACK) -> (0..1).map(item::anchor).firstOrNull { joint(it, item)?.links?.size == 1 }
    else -> null
}

private const val FARTHEST_PAD = 10_000_000
