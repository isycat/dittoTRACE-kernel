package dittotrace.routing

import dittotrace.board.Board
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Pad
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.largestClearance
import dittotrace.board.shape
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.nearestPoint
import dittotrace.geometry.simplify
import dittotrace.model.Layer
import dittotrace.model.Uuid
import kotlin.random.Random

/** Why a route can not start. */
enum class RouteRefusal {
    /** There is nothing to start on, though this way of routing needs something. */
    NOTHING_THERE,

    /** The hole there has no copper to join. */
    UNPLATED_HOLE,

    /** The area there allows no tracks. */
    KEEPOUT,

    /** There is a text there. */
    TEXT,

    /** Even the narrowest track would be too close to something. */
    TOO_CLOSE,

    /** The net has no tuning profile that says how fast signals are on the layer. */
    NO_DELAYS,

    /** The gap between the two tracks would be less than the board allows. */
    GAP_TOO_NARROW,

    /** The net is not one of a pair, or its partner is not on the board or not near. */
    NO_PARTNER,

    /** What is there can not be routed, dragged or tuned this way. */
    NOT_POSSIBLE,
}

/** What the route under way does to the board: ids of what it takes away, what it puts there, and the lines that follow the pointer. */
class RouteChanges(val removed: Set<Uuid>, val added: List<RoutedItem>, val heads: List<Line>)

/**
 * Routes tracks on the board of a [RuleBook]. A route is started, moved with the pointer, and fixed; [commit] then gives the board
 * with it. One route is under way at a time, and one thread uses a router.
 */
class Router(book: RuleBook, var settings: RoutingSettings = RoutingSettings(), private val random: Random = Random.Default) {
    private val rules = BoardRoutingRules(book)
    private var world = BoardWorld(rules).world(settings.cornerMode)
    private var placement: Placement? = null
    private var drag: Drag? = null
    private var dragResult: World? = null

    private var sizes = RouteSizes()

    /** The footprints that move as they are with their pads. */
    private var dragged: Set<PlacedItem> = emptySet()

    /** The rules, with the board as it is without the route under way. */
    val book: RuleBook get() = rules.book
    val board: Board get() = book.facts.board
    val isRouting: Boolean get() = placement != null || drag != null
    val numbers: BoardLayerNumbers get() = rules.numbers

    /** The nets of the route under way. */
    val nets: List<Int> get() = placement?.nets ?: drag?.nets.orEmpty()

    /** The layer that the route under way is on. */
    val layer: Layer get() = placement?.let { rules.boardLayer(it.layer) } ?: Layer.UNDEFINED
    val end: Point? get() = placement?.end

    private val current: World get() = placement?.world ?: drag?.world ?: world

    /** What there is at [p]. */
    fun at(p: Point): List<RoutedItem> = current.at(p)

    /** What there is within [reach] of [p]. */
    fun near(p: Point, reach: Int): List<RoutedItem> {
        val spot = RoutedSegment(Segment(p, p), 1, LayerRange.ALL, NoNet.NEVER)
        val search = ObstacleSearch(ignoresOwnNet = false, isLenient = false, clearance = { _, _ -> reach }, overridesExempt = true)
        return current.findObstacles(spot, search).map { it.item }.distinct()
    }

    /** What the pair under way could end at next to [p]: first the things right there, then the nearest track or pad of a pair. */
    fun pairTargets(p: Point, sizes: RouteSizes): List<RoutedItem> {
        val spot = RoutedSegment(Segment(p, p), sizes.pairGap + 2 * sizes.pairWidth, LayerRange.ALL, NoNet.NEVER)
        val near = current.findObstacles(spot, ObstacleSearch(ignoresOwnNet = false)).map { it.item }.distinct()
            .filter { rules.pairOf(it) != null && it.shape(it.layers.start) != null }
            .map { it to checkNotNull(it.shape(it.layers.start)).distanceTo(p) }
        val nearest = listOf(true, false).map { sign -> near.filter { rules.polarity(it.first.net) > 0 == sign }.minByOrNull { it.second } }
        val isBetween = nearest.all { it != null && it.second < sizes.pairGap }
        val best = if (isBetween) nearest.filterNotNull().minByOrNull { it.second } else null
        return (near.filter { it.second <= 0 }.map { it.first } + listOfNotNull(best?.first)).distinct()
    }

    /** Everything the router keeps clear of, told by what and where it is. */
    internal fun pieces(): List<String> = world.all.filter { !it.isVirtual }.map {
        "${it.kind} ${it.parent?.item?.id} ${it.net} ${it.layers} ${it.shape(it.layers.start)?.box} ${it.marks}"
    }

    /** What stands for [item], a pad, a track, a via or a drawing. */
    fun itemOf(item: PlacedItem): RoutedItem? = world.itemsOf(item).firstOrNull()

    /** The sizes that a route has that starts at [at], perhaps on [item]. */
    fun sizes(choices: SizeChoices, item: RoutedItem?, layer: Layer, at: Point): RouteSizes =
        SizeFinder(world, rules, choices, item, numbers.number(layer), at).sizes()

    /** Starts a single track at [at] on [layer], perhaps on [item]. Gives why it can not, or null. */
    fun startTrack(at: Point, item: RoutedItem?, layer: Layer, sizes: RouteSizes): RouteRefusal? {
        stop()
        val number = numbers.number(layer)
        refusal(at, number)?.let { return it }
        if (!settings.allowsViolations && !hasRoom(at, item, number, sizes)) return RouteRefusal.TOO_CLOSE
        val placer = LinePlacer(world, settings, sizes)
        placer.switchLayer(number)
        this.sizes = sizes
        return begin(placer, at, item)
    }

    /** Starts a differential pair at [at] on [item], a pad, a via or a track of one of its nets. Gives why it can not, or null. */
    fun startPair(at: Point, item: RoutedItem?, layer: Layer, sizes: RouteSizes): RouteRefusal? {
        stop()
        val number = numbers.number(layer)
        if (!settings.allowsViolations) {
            if (sizes.pairGap < sizes.leastClearance) return RouteRefusal.GAP_TOO_NARROW
            refusal(at, number)?.let { return it }
        }
        if (item == null) return RouteRefusal.NOTHING_THERE
        val placer = PairPlacer(world, settings, sizes)
        placer.switchLayer(number)
        this.sizes = sizes
        return if (begin(placer, at, item) == null) null else RouteRefusal.NO_PARTNER
    }

    /** Starts to make the track or the pair of [item] longer from [at] on. Gives why it can not, or null. */
    fun startTuning(at: Point, item: RoutedItem?, mode: TuneMode, settings: MeanderSettings): RouteRefusal? {
        stop()
        val piece = item as? LinkedItem ?: return RouteRefusal.NOTHING_THERE
        if (mode != TuneMode.TRACK && world.pairOf(piece) == null) return RouteRefusal.NO_PARTNER
        val meter = PathMeter(book, numbers)
        if (settings.isInTime &&
            meter.lengthForDelay(1, piece.layers.start, meter.profile(piece.net)) == null
        ) {
            return RouteRefusal.NO_DELAYS
        }
        return begin(Tuner(world, meter, mode, settings), at, item)
    }

    /**
     * Starts to move the tracks of [others] away from the track of [item]: from the part of it that is between [at] and where the
     * route is moved to. Gives why it can not, or null.
     */
    fun startSpreading(at: Point, item: RoutedItem?, others: List<RoutedItem>): RouteRefusal? {
        stop()
        if (item == null) return RouteRefusal.NOTHING_THERE
        return begin(TrackSpreader(world, settings, others.filterIsInstance<LinkedItem>()), at, item)
    }

    /** The tuning under way. Its settings can be changed, and hold from the next [move] on. */
    val tuning: Tuner? get() = placement as? Tuner

    private fun begin(placer: Placement, at: Point, item: RoutedItem?): RouteRefusal? {
        if (!placer.start(at, item)) return RouteRefusal.NOT_POSSIBLE
        placement = placer
        return null
    }

    /**
     * Starts to drag [items], held at [at]: tracks and vias, or whole footprints and pads by themselves with whatever else is to
     * move along. Tracks turn by any angle where [isFree]. With [asBlock] all of the items keep their form. Gives why that can not be, or null.
     */
    fun startDrag(at: Point, items: List<PlacedItem>, isFree: Boolean = settings.isFreeAngle, asBlock: Boolean = false): RouteRefusal? {
        stop()
        val pieces = items.flatMap { item -> if (item is FootprintItem) item.parts else listOf(item) }.flatMap(world::itemsOf)
        if (pieces.isEmpty()) return RouteRefusal.NOTHING_THERE
        val tracks = pieces.filter { it.isOf(Kinds.TRACK) }
        val new = when {
            asBlock || pieces.any { it is Solid } -> BlockDrag(world, settings, isFree)
            tracks.size > 1 || (
                settings.keepsPairsTogether && tracks.any {
                    rules.coupledNet(it.net) != null
                }
                ) -> MultiDrag(world, settings)
            else -> TrackDrag(world, settings, isFree)
        }
        if (!new.start(at, pieces)) return RouteRefusal.NOT_POSSIBLE
        drag = new
        dragged = items.filterTo(HashSet()) { it is FootprintItem }
        return null
    }

    /** Whether something at [at] can not be routed from. Something there that can goes before it. */
    private fun refusal(at: Point, layer: Int): RouteRefusal? {
        if (settings.allowsViolations) return null
        var refusal: RouteRefusal? = null
        for (item in world.at(at)) {
            if (layer !in item.layers || (item as? Solid)?.isEdge == true) continue
            if (item.isRoutable) return null
            val parent = item.parent ?: continue
            refusal = when {
                (parent.item as? Pad)?.kind == Pad.Kind.HOLE -> RouteRefusal.UNPLATED_HOLE
                parent is ZoneItem -> RouteRefusal.KEEPOUT
                parent.item is BoardText || parent.item is BoardTextBox -> RouteRefusal.TEXT
                else -> refusal
            }
        }
        return refusal
    }

    private fun hasRoom(at: Point, item: RoutedItem?, layer: Int, sizes: RouteSizes): Boolean {
        val path = Polyline(listOf(at)).also { it.add(at, allowDuplicate = true) }
        return listOf(sizes.trackWidth, sizes.leastTrackWidth).any { width ->
            world.firstObstacle(Line(path, width, LayerRange.of(layer), item?.net ?: NoNet.NEVER)) == null
        }
    }

    /** Takes the route under way to [to], where [end] is. */
    fun move(to: Point, end: RoutedItem? = null): Boolean = placement?.move(to, end) ?: (drag?.move(to) == true)

    /**
     * Keeps what is routed so far. Whether the route is complete with that. What is dragged stays where it is if it can, and with
     * [isLast] also if that breaks rules.
     */
    fun fix(at: Point, end: RoutedItem? = null, isLast: Boolean = false): Boolean {
        placement?.let { return it.fix(at, end, isLast) }
        dragResult = drag?.result(isLast)
        return dragResult != null
    }

    /** Takes back what was fixed last, and gives where the route was. */
    fun undo(): Point? = placement?.undo()

    /** Has the route end in a via, or not any more. */
    fun toggleVia() {
        placement?.let { it.placesVia = !it.placesVia }
    }

    fun switchLayer(layer: Layer): Boolean = placement?.switchLayer(numbers.number(layer)) == true

    fun flipPosture() {
        placement?.flipPosture()
    }

    fun resize(sizes: RouteSizes) {
        this.sizes = sizes
        placement?.resize(sizes)
    }

    /** Where the route under way can go on to, to complete its net: the nearest thing that is not joined to it yet. */
    fun nextAnchor(): NextAnchor? {
        val route = placement ?: return null
        val track = route.traces.firstOrNull() ?: return null
        if (track.segmentCount > 0) return route.world.nextAnchor(track)
        val joint = route.world.joint(route.start, route.layer, route.nets.first()) ?: return null
        return route.world.nearestUnjoined(joint)?.let { (item, anchor) -> NextAnchor(item.anchor(anchor), item.layers, item) }
    }

    /** Takes the route under way to its next anchor and fixes it there. Whether it got there. */
    fun finish(): Boolean {
        val route = placement ?: return false
        val next = nextAnchor() ?: return false
        var steps = FINISH_STEPS
        do {
            val before = route.end
            route.move(next.at, next.item)
            steps--
        } while (steps > 0 && route.end != before)
        return route.end == next.at && route.layer in next.layers && route.fix(next.at, next.item)
    }

    /** Commits the route under way, and starts another from its next anchor back to where it is now. Gives why it can not, or null. */
    fun continueFromEnd(): RouteRefusal? {
        val route = placement ?: return RouteRefusal.NOTHING_THERE
        val next = nextAnchor() ?: return RouteRefusal.NOTHING_THERE
        val end = route.end
        val number = if (route.layer in next.layers) route.layer else next.layers.start
        val isPair = route is PairPlacer
        commit()
        val item = world.at(next.at).firstOrNull { it.net == next.item.net && it.kind == next.item.kind && number in it.layers }
        val layer = numbers.layer(number)
        val refusal = if (isPair) startPair(next.at, item, layer, sizes) else startTrack(next.at, item, layer, sizes)
        if (refusal == null) move(end)
        return refusal
    }

    /** Cuts [track] in two at [at]. */
    fun breakTrack(track: PlacedItem, at: Point): Board {
        stop()
        val branch = world.branch()
        val isCut = world.itemsOf(track).firstOrNull()?.let { branch.split(it, at) } == true
        if (isCut) sync(book.after(RouteCommit(board, branch, numbers, random).board()))
        return board
    }

    /**
     * Puts [way] in the place of what the track between its ends on [layer] does now, so without the turns there. False where no
     * track has both ends of [way].
     */
    fun replaceWay(way: Polyline, layer: Layer, net: Int?): Boolean {
        stop()
        val branch = world.branch()
        val line = lineThrough(way.first(), way.last(), numbers.number(layer), net, branch) ?: return false
        val parts = line.path.splitBetween(line.path.nearestPoint(way.first()), line.path.nearestPoint(way.last()))
        val path = Polyline()
        for (part in listOf(parts.before, way, parts.after)) path.add(part)
        path.simplify(0)
        branch.takeOut(line)
        branch.add(line.like(path))
        sync(book.after(RouteCommit(board, branch, numbers, random).board()))
        return true
    }

    private fun lineThrough(start: Point, end: Point, layer: Int, net: Int?, world: World): Line? =
        listOf(start, end).firstNotNullOfOrNull { p ->
            world.at(p).asSequence().filterIsInstance<LinkedItem>()
                .filter { it !is RoutedVia && layer in it.layers && (net == null || it.net == net) }
                .map { world.lineOf(it, followsLocked = true, allowsWidthChange = false) }
                .firstOrNull { it.path.isOnEdge(start, 1) && it.path.isOnEdge(end, 1) }
        }

    /** What the route under way changes, or null where there is none. */
    fun changes(): RouteChanges? {
        if (!isRouting) return null
        val now = current
        val heads = placement?.traces ?: drag?.dragged?.filterIsInstance<Line>()
        return RouteChanges(now.removed.mapNotNullTo(LinkedHashSet()) { it.parent?.item?.id }, now.added, heads.orEmpty())
    }

    /** Puts on the board what was fixed of the route, and ends it. */
    fun commit(): Board {
        (placement?.result() ?: dragResult)?.let { sync(book.after(RouteCommit(board, it, numbers, random, dragged).board())) }
        stop()
        return board
    }

    /** Ends the route and drops it. */
    fun stop() {
        if (!isRouting) return
        placement = null
        drag = null
        dragResult = null
        dragged = emptySet()
        world.clearRanks()
    }

    /** Goes on with [book], the same rules for a later state of the board. A route under way is dropped. */
    fun sync(book: RuleBook) {
        stop()
        val older = rules.book.facts.view
        val hasOtherLayers = book.facts.board.layers != older.board.layers
        rules.renew(book)
        if (hasOtherLayers) {
            world = BoardWorld(rules).world(settings.cornerMode)
            return
        }
        val maker = BoardWorld(rules)
        book.facts.view.changesSince(older) { _, before, after ->
            before?.let(maker::partsIn)?.flatMap(world::itemsOf)?.forEach(world::remove)
            after?.let(maker::routed)?.forEach(world::add)
        }
        world.largestClearance = maxOf(world.largestClearance, book.largestClearance() + BoardRoutingRules.LENIENCY)
    }

    private companion object {
        const val FINISH_STEPS = 5
    }
}
