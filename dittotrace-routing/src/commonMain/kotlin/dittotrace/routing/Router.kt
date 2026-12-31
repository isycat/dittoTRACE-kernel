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
import dittotrace.work.Progress
import dittotrace.work.StopSign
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
class Router(book: RuleBook, settings: RoutingSettings = RoutingSettings(), internal val random: Random = Random.Default) {
    /** How routes are made. Another mode holds at once: the route under way goes on with it from what was fixed of it. */
    var settings: RoutingSettings = settings
        set(new) {
            val old = field
            field = new
            if (new != old) follow(new)
        }

    internal val rules = BoardRoutingRules(book)
    internal var world = BoardWorld(rules).world(settings.cornerMode)
        private set
    internal var placement: Placement? = null
    internal var drag: Drag? = null
    private var dragResult: World? = null

    /** What the drag under way began with. */
    internal var grip: Grip? = null

    /** What the drag under way holds, and how one is made that holds the same. */
    internal class Grip(val at: Point, val pieces: List<RoutedItem>, val make: (RoutingSettings) -> Drag) {
        var to: Point? = null
    }

    internal var sizes = RouteSizes()

    /** The footprints that move as they are with their pads. */
    internal var dragged: Set<PlacedItem> = emptySet()

    /** The rules, with the board as it is without the route under way. */
    val book: RuleBook get() = rules.book
    val board: Board get() = book.facts.board
    val isRouting: Boolean get() = placement != null || drag != null
    val numbers: BoardLayerNumbers get() = rules.numbers

    /**
     * Cuts a [move] short when it goes up, as when the pointer is somewhere else by then. The route is whole after that, but
     * may be as it was before or not go all the way, and the next [move] takes it on.
     */
    var stopSign: StopSign = StopSign.NEVER
        set(sign) {
            field = sign
            world.stopSign = sign
        }

    /** Hears how far a [move] is that takes long. It is told 1 when the move is over, unless that was stopped. */
    var progress: Progress = Progress.NONE

    private fun follow(settings: RoutingSettings) = watched {
        placement?.change(settings)
        val grip = grip ?: return@watched
        world.clearRanks()
        val new = grip.make(settings)
        if (!new.start(grip.at, grip.pieces)) return@watched
        drag = new
        dragResult = null
        grip.to?.let(new::move)
    }

    private fun <T> watched(work: () -> T): T {
        if (progress === Progress.NONE) return work()
        world.watch = MoveWatch(progress)
        try {
            return work().also { if (!world.isStopped) progress.report(1.0) }
        } finally {
            world.watch = null
        }
    }

    /** The nets of the route under way. */
    val nets: List<Int> get() = placement?.nets ?: drag?.nets.orEmpty()

    /** The layer that the route under way is on. */
    val layer: Layer get() = placement?.let { rules.boardLayer(it.layer) } ?: Layer.UNDEFINED
    val end: Point? get() = placement?.end

    internal val current: World get() = placement?.world ?: drag?.world ?: world

    /** The tuning under way. Its settings can be changed, and hold from the next [move] on. */
    val tuning: Tuner? get() = placement as? Tuner

    /** The tracks under way that are routed at once. */
    val bundle: BundlePlacer? get() = placement as? BundlePlacer

    /** Takes the route under way to [to], where [end] is. */
    fun move(to: Point, end: RoutedItem? = null): Boolean = watched {
        grip?.to = to
        placement?.move(to, end) ?: (drag?.move(to) == true)
    }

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
        grip = null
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
            world.stopSign = stopSign
            return
        }
        val maker = BoardWorld(rules)
        book.facts.view.changesSince(older) { _, before, after ->
            before?.let(maker::partsIn)?.flatMap(world::itemsOf)?.forEach(world::remove)
            after?.let(maker::routed)?.forEach(world::add)
        }
        world.largestClearance = maxOf(world.largestClearance, book.largestClearance() + BoardRoutingRules.LENIENCY)
    }
}
