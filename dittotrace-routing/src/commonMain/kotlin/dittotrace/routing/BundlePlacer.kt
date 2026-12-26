package dittotrace.routing

import dittotrace.geometry.Direction
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.add
import dittotrace.geometry.cornerTrace
import dittotrace.geometry.first
import dittotrace.geometry.last
import dittotrace.geometry.simplify
import kotlin.math.abs

/**
 * Routes several tracks at once, beside each other and as close as the rules allow or at a chosen [gap]. They leave where they start
 * side by side, come together, and turn together. What was fixed of their way stays; the tracks themselves are made anew with
 * each move.
 */
class BundlePlacer(private val board: World, private var settings: RoutingSettings, starts: List<BundleStart>) : Placement {
    /** What is needed to take a fix back. */
    private class Stage(val leg: Leg, val kept: Polyline?, val strip: Strip?, val keptWorld: World?, val fixed: World?, val layer: Int)

    /** The tracks on one layer: what they start from, and the world without them. */
    private class Leg(val starts: List<BundleStart>, val base: World, val shove: Shove)

    /** The tracks as they lie in a world that made room for them. */
    private class Laid(val world: World, val lines: List<Line>, val shape: BundleShape, val isWhole: Boolean, val isClear: Boolean = true)

    private var leg = newLeg(starts, board)
    private var laid: Laid? = null
    private val stages = ArrayList<Stage>()
    private var fixed: World? = null

    /** What was fixed of the middle of the bundle on this layer, and the order that it has. */
    private var kept: Polyline? = null
    private var strip: Strip? = null

    /** The world without the tracks as it was when a part of them was fixed. */
    private var keptWorld: World? = null
    private var isIdle = false
    private var turnsLate = false

    /** Where the tracks are to go, which is further than they are where they do not get there. */
    private var goal: Point? = null
    private var goalItem: RoutedItem? = null

    /** How far apart the edges of the tracks are; null for as close as the rules allow. */
    var gap: Int? = null
        set(value) {
            field = value
            if (kept == null) strip = null
        }

    var viaLine: ViaLine = ViaLine.ROW

    override var start: Point = middleOf(starts.map { it.at })
        private set
    override var end: Point = start
        private set
    override var layer: Int = 0
        private set
    override var placesVia: Boolean = false
    override val hasFixed: Boolean get() = fixed != null
    override val nets: List<Int> = starts.map { it.net }.distinct()
    override val traces: List<Line> get() = laid?.lines.orEmpty()
    override val world: World get() = laid?.world ?: leg.base

    /** Whether the route is where each track ends at something of its net. */
    val isWhole: Boolean get() = laid?.isWhole == true

    override fun result(): World? = fixed

    private fun newLeg(starts: List<BundleStart>, from: World): Leg {
        val base = from.branch()
        for (start in starts) (start.item as? RoutedSegment)?.let { base.split(it, start.at) }
        return Leg(starts, base, Shove(base, settings))
    }

    override fun start(at: Point, item: RoutedItem?): Boolean {
        end = at
        return leg.starts.size > 1 && leg.starts.all { it.item == null || layer in it.item.layers }
    }

    override fun move(to: Point, end: RoutedItem?): Boolean {
        goal = to
        goalItem = end
        if (isIdle) return false
        val new = end?.takeIf(::isGoal)?.let(::landed) ?: laidTo(to) ?: laidTowards(to) ?: return false
        laid = new
        this.end = endOf(new)
        return true
    }

    /** Whether the tracks can end at [item], and not only pass it. */
    private fun isGoal(item: RoutedItem): Boolean = !placesVia && item.net in nets && leg.starts.none { it.item === item }

    private fun endOf(laid: Laid): Point = laid.shape.trunk?.takeIf { !laid.isWhole }?.last() ?: middleOf(laid.lines.map { it.path.last() })

    /** As far towards [to] as there is a way, from where the bundle is now. */
    private fun laidTowards(to: Point): Laid? {
        val from = laid?.let(::endOf) ?: start
        var near = 0.0
        var far = 1.0
        var best: Laid? = null
        repeat(HALVINGS) {
            val share = (near + far) / 2
            val by = to - from
            val new = laidTo(from + Point((by.x * share).toInt(), (by.y * share).toInt()))
            if (new == null) {
                far = share
            } else {
                near = share
                best = new
            }
        }
        return best
    }

    private fun shaper(to: Point): BundleShaper {
        val strip = strip ?: leg.base.bestStrip(leg.starts, to, layer, gap)
        return BundleShaper(strip, turnsLate)
    }

    private fun laidTo(to: Point): Laid? {
        val shaper = shaper(to)
        val trunk = shaper.trunkTo(to, kept)
        val direct = shaped(shaper, trunk, to)
        if (settings.mode == RouteMode.MARK_OBSTACLES) return direct?.let(::over)
        val shapes = sequence {
            if (direct != null) yield(direct)
            for (kinds in if (settings.mode == RouteMode.SHOVE) listOf(Kinds.SOLID, Kinds.ANY) else listOf(Kinds.ANY)) {
                trunk?.let { ledAround(shaper, it, kinds) }?.let { shaped(shaper, it, to) }?.let { yield(it) }
            }
        }
        if (settings.mode == RouteMode.SHOVE) {
            shapes.firstNotNullOfOrNull(::shoving)?.let { return it }
        }
        return shapes.firstNotNullOfOrNull(::beside) ?: direct?.let(::around)
    }

    private fun shaped(shaper: BundleShaper, trunk: Polyline?, to: Point): BundleShape? = when {
        placesVia -> shaper.withVias(trunk, to, viaLine)
        trunk == null -> shaper.cutAt(to)
        else -> shaper.along(trunk)
    }

    /** The trunk with its last part, which is not fixed yet, led around things of [kinds] as if it was one wide track. */
    private fun ledAround(shaper: BundleShaper, trunk: Polyline, kinds: Int): Polyline? {
        val from = kept?.last() ?: shaper.origin
        val last = shaper.finder.lead(from, shaper.wayAt(kept), trunk.last())
        val wide = Line(last, shaper.strip.width.toInt() + 1, LayerRange.of(layer), NoNet.NEVER)
        val sides = leg.starts.map { RoutedSegment(Segment(it.at, it.at), it.sizes.trackWidth, wide.layers, it.net) }
        val own = leg.starts.mapNotNull { it.item }
        val walkaround = Walkaround(leg.base, settings.walkaroundSteps)
        walkaround.kinds = kinds
        walkaround.filter = { item, _ -> own.none { it === item || it === (item as? Hole)?.owner } }
        walkaround.clearance = { item, _ -> sides.maxOf { board.rules.clearance(item, it, isLenient = false) } }
        val walk = walkaround.route(wide, listOf(Walkaround.Way.SHORTEST)).getValue(Walkaround.Way.SHORTEST)
        val path = walk.line.path.also { it.simplify() }
        val isFit = walk.state == Walkaround.State.DONE && path.segmentCount > 0 && Direction.of(path.segment(0)) == shaper.wayAt(kept) &&
            path.segment(0).length >= shaper.strip.margin
        return if (isFit) shaper.joined(kept, path) else null
    }

    // The tracks in the world.

    private fun linesOf(shape: BundleShape): List<Line> = shape.strip.starts.zip(shape.paths) { start, path ->
        val source = start.item?.takeIf { it.isOf(Kinds.TRACK) }?.source
        Line(path, start.sizes.trackWidth, LayerRange.of(layer), start.net, source).also {
            if (shape.hasVias) it.appendVia(RoutedVia(path.last(), start.sizes.via, start.net))
        }
    }

    /** Whether nothing of [world] is in the way of one of [lines], nor they in that of each other. */
    private fun areClear(world: World, lines: List<Line>): Boolean {
        val trial = world.branch()
        return lines.all { line -> (trial.firstObstacle(line) == null).also { if (it) trial.put(line) } }
    }

    private fun beside(shape: BundleShape, isWhole: Boolean = false): Laid? {
        val lines = linesOf(shape)
        return if (areClear(leg.base, lines)) Laid(leg.base, lines, shape, isWhole) else null
    }

    private fun over(shape: BundleShape, isWhole: Boolean = false): Laid {
        val lines = linesOf(shape)
        return Laid(leg.base, lines, shape, isWhole, isClear = areClear(leg.base, lines))
    }

    /** The tracks where others make room for them. */
    private fun shoving(shape: BundleShape, isWhole: Boolean = false): Laid? {
        val shove = leg.shove
        val lines = linesOf(shape)
        val isStuck = lines.any { leg.base.firstObstacle(it, Kinds.SOLID) != null }
        if (isStuck || lines.any { it.segmentCount == 0 }) return null
        shove.clearHeads()
        for (line in lines) shove.add(line.loose())
        if (!shove.run()) return null
        val now = lines.mapIndexed { i, line -> (if (shove.isChanged(i)) shove.line(i) else null) ?: line }
        return if (areClear(shove.current, now)) Laid(shove.current, now, shape, isWhole) else null
    }

    /** The tracks each led around what is in its way, and clear of those before it. */
    private fun around(shape: BundleShape, isWhole: Boolean = false): Laid? {
        val lines = linesOf(shape)
        if (shape.hasVias || lines.any { it.segmentCount == 0 }) return null
        val orders =
            listOf(lines.indices.toList(), lines.indices.reversed().toList(), lines.indices.sortedBy { abs(2 * it - lines.lastIndex) })
        val best = orders.mapNotNull { inTurn(lines, it) }.minByOrNull { found -> found.sumOf { it.path.length } } ?: return null
        return Laid(leg.base, best, shape, isWhole)
    }

    /** The [lines] led around what is in their way one after another, in this [order]. */
    private fun inTurn(lines: List<Line>, order: List<Int>): List<Line>? {
        val trial = leg.base.branch()
        val found = lines.toMutableList()
        for (i in order) {
            val line = trial.shortestWay(lines[i], settings, MOST_GROWTH, clustersOwnNet = false) ?: return null
            found[i] = line.loose()
            trial.put(found[i])
        }
        return found
    }

    private fun World.put(line: Line) {
        add(line.loose().also { it.removeVia() })
        line.via?.let { add(it.with(lineage = Lineage())) }
    }

    // Where the tracks end.

    /** The tracks up to what each can end at beside [end], where all of them get there. */
    private fun landed(end: RoutedItem): Laid? {
        val goals = goalsBeside(end) ?: return null
        val shaper = shaper(middleOf(goals.values.map { it.at }))
        val targets = shaper.strip.starts.map(goals::getValue)
        val shapes = Direction.entries.mapNotNull { way ->
            val order = Strip(leg.base, way.opposite, targets, layer, gap)
            // The tracks may not have to cross: seen from the other side their order is the other way round.
            if (order.starts != targets.asReversed()) null else shaper.landing(order, targets.map { it.at }, way, kept)
        }.sortedBy { shape -> shape.paths.sumOf { it.length } }
        if (settings.mode == RouteMode.MARK_OBSTACLES) return shapes.firstOrNull()?.let { over(it, isWhole = true) }
        val isShoving = settings.mode == RouteMode.SHOVE
        val found = shapes.firstNotNullOfOrNull { beside(it, isWhole = true) }
            ?: (if (isShoving) shapes.firstNotNullOfOrNull { shoving(it, isWhole = true) } else null)
            ?: shapes.firstNotNullOfOrNull { around(it, isWhole = true) }
        return found ?: eachLanded(shaper, targets)
    }

    /** The tracks as they are now, each led on by itself to its target. */
    private fun eachLanded(shaper: BundleShaper, targets: List<BundleStart>): Laid? {
        val trunk = kept ?: laid?.shape?.trunk
        val shape = (if (trunk == null) shaper.cutAt(shaper.origin) else shaper.along(trunk)) ?: return null
        val shapes = listOf(true, false).map { startsDiagonal ->
            val paths = shape.paths.zip(targets) { path, target ->
                path.copy().also {
                    it.add(cornerTrace(path.last(), target.at, startsDiagonal))
                    it.simplify()
                }
            }
            BundleShape(shape.strip, shape.fan, shape.trunk, paths)
        }
        return shapes.firstNotNullOfOrNull { around(it, isWhole = true) }
    }

    /** What each track can end at: the thing of its net that is nearest to [end] and not joined to its start; null where one has none. */
    private fun goalsBeside(end: RoutedItem): Map<BundleStart, BundleStart>? {
        val center = end.anchor(0)
        return leg.starts.associateWith { start ->
            val joint = start.item?.let { leg.base.joint(start.at, it) }
            val joined: Set<RoutedItem> = joint?.let { leg.base.jointsJoinedTo(it) }.orEmpty().flatMapTo(HashSet()) { it.links }
            val goal = if (end.net == start.net && end !in joined) {
                end
            } else {
                leg.base.itemsOfNet(start.net, Kinds.SOLID or Kinds.VIA).filter { layer in it.layers && it !in joined && it !== start.item }
                    .minByOrNull { (it.anchor(0) - center).squaredLength }
            }
            BundleStart((goal ?: return null).let { anchorNear(it, center) }, goal, start.sizes)
        }
    }

    private fun anchorNear(item: RoutedItem, p: Point): Point = (0 until item.anchorCount).map(item::anchor).minBy {
        (it - p).squaredLength
    }

    /** Takes the tracks to what their nets have next, wherever that is. Whether all got there and are fixed. */
    fun finish(): Boolean {
        val first = leg.starts.firstNotNullOfOrNull { start ->
            val joint = start.item?.let { leg.base.joint(start.at, it) } ?: return@firstNotNullOfOrNull null
            leg.base.nearestUnjoined(joint, Kinds.SOLID or Kinds.VIA)?.first?.takeIf { layer in it.layers }
        } ?: return false
        return move(first.anchor(0), first) && isWhole && fix(end, first)
    }

    // Keeping it.

    override fun fix(at: Point, end: RoutedItem?, isLast: Boolean): Boolean {
        val now = laid ?: return false
        if (now.lines.all { it.segmentCount == 0 } || (!now.isClear && !settings.allowsViolations)) return false
        stages += Stage(leg, kept, strip, keptWorld, fixed, layer)
        val latest = now.world.branch()
        val isComplete = now.isWhole || isLast
        if (isComplete && settings.removesLoops) for (line in now.lines) latest.removeLoops(line.loose())
        for (line in now.lines) latest.put(line)
        fixed = latest
        isIdle = isComplete
        when {
            isComplete -> Unit
            now.shape.hasVias -> goOnFromVias(now, latest)
            else -> {
                kept = now.shape.trunk
                strip = now.shape.strip
                keptWorld = now.world
                start = this.end
            }
        }
        return isComplete
    }

    private fun goOnFromVias(now: Laid, latest: World) {
        val starts = now.shape.strip.starts.zip(now.lines) { start, line ->
            val at = line.path.last()
            BundleStart(at, latest.via(checkNotNull(line.via).handle), start.sizes)
        }
        leg = newLeg(starts, latest)
        kept = null
        strip = null
        keptWorld = null
        laid = null
        goal = null
        placesVia = false
        start = end
    }

    override fun undo(): Point? {
        val stage = stages.removeLastOrNull() ?: return null
        val was = end
        leg = stage.leg
        kept = stage.kept
        strip = stage.strip
        keptWorld = stage.keptWorld
        fixed = stage.fixed
        layer = stage.layer
        start = kept?.last() ?: middleOf(leg.starts.map { it.at })
        laid = null
        goal = null
        isIdle = false
        placesVia = false
        return was
    }

    // What can change on the way.

    override fun switchLayer(layer: Int): Boolean {
        val isFree = kept == null && leg.starts.all { it.item == null || it.item.leadsTo(layer) }
        if (!isFree) return isIdle.also { if (it) this.layer = layer }
        this.layer = layer
        laid = null
        goalItem = null
        moveAgain()
        return true
    }

    private fun moveAgain() {
        goal?.let { move(it, goalItem) }
    }

    override fun change(settings: RoutingSettings) {
        val isOther = settings.mode != this.settings.mode
        this.settings = settings
        leg.shove.settings = settings
        if (isIdle || !isOther) return
        // What moved for the part that is fixed stays there.
        val base = keptWorld ?: leg.base
        leg = Leg(leg.starts, base, Shove(base, settings))
        // Where the way so far relied on the other mode, it is found again from the start.
        laid = null
        moveAgain()
    }

    override fun flipPosture() {
        turnsLate = !turnsLate
        moveAgain()
    }

    override fun resize(sizes: RouteSizes) {
        if (isIdle || kept != null) return
        val starts = leg.starts.map { start ->
            val width = if (sizes.isTrackWidthChosen) sizes.trackWidth else start.sizes.trackWidth
            start.with(start.sizes.copy(trackWidth = width, via = sizes.via))
        }
        leg = Leg(starts, leg.base, leg.shove)
        strip = null
    }

    private companion object {
        const val HALVINGS = 4
        const val MOST_GROWTH = 3.0

        fun middleOf(points: List<Point>): Point =
            Point((points.sumOf { it.x.toLong() } / points.size).toInt(), (points.sumOf { it.y.toLong() } / points.size).toInt())
    }
}
