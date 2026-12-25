package dittotrace.routing

import dittotrace.board.Board
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Pad
import dittotrace.board.rules.RuleBook
import dittotrace.board.rules.largestClearance
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.add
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
class Router(book: RuleBook, var settings: RoutingSettings = RoutingSettings(), internal val random: Random = Random.Default) {
    internal val rules = BoardRoutingRules(book)
    internal var world = BoardWorld(rules).world(settings.cornerMode)
    internal var placement: Placement? = null
    internal var drag: Drag? = null
    private var dragResult: World? = null

    internal var sizes = RouteSizes()

    /** The footprints that move as they are with their pads. */
    internal var dragged: Set<PlacedItem> = emptySet()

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

    internal val current: World get() = placement?.world ?: drag?.world ?: world

    /** The tuning under way. Its settings can be changed, and hold from the next [move] on. */
    val tuning: Tuner? get() = placement as? Tuner

    /** Whether something at [at] can not be routed from. Something there that can goes before it. */
    internal fun refusal(at: Point, layer: Int): RouteRefusal? {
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

    internal fun hasRoom(at: Point, item: RoutedItem?, layer: Int, sizes: RouteSizes): Boolean {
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
