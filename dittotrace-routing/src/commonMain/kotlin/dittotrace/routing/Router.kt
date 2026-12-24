package dittotrace.routing

import dittotrace.board.Board
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Pad
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.ZoneItem
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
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

    /** The rules, with the board as it is without the route under way. */
    val book: RuleBook get() = rules.book
    val board: Board get() = book.facts.board
    val isRouting: Boolean get() = placement != null
    val numbers: BoardLayerNumbers get() = rules.numbers

    /** The nets of the route under way. */
    val nets: List<Int> get() = placement?.nets.orEmpty()

    /** The layer that the route under way is on. */
    val layer: Layer get() = placement?.let { rules.boardLayer(it.layer) } ?: Layer.UNDEFINED
    val end: Point? get() = placement?.end

    /** What there is at [p]. */
    fun at(p: Point): List<RoutedItem> = (placement?.world ?: world).at(p)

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
        return begin(placer, at, item)
    }

    private fun begin(placer: Placement, at: Point, item: RoutedItem?): RouteRefusal? {
        if (!placer.start(at, item)) return RouteRefusal.NOT_POSSIBLE
        placement = placer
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
    fun move(to: Point, end: RoutedItem? = null): Boolean = placement?.move(to, end) == true

    /** Keeps what is routed so far. Whether the route is complete with that. */
    fun fix(at: Point, end: RoutedItem? = null, isLast: Boolean = false): Boolean = placement?.fix(at, end, isLast) == true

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
        placement?.resize(sizes)
    }

    /** What the route under way changes, or null where there is none. */
    fun changes(): RouteChanges? = placement?.let { route ->
        val now = route.world
        RouteChanges(now.removed.mapNotNullTo(LinkedHashSet()) { it.parent?.item?.id }, now.added, route.traces)
    }

    /** Puts on the board what was fixed of the route, and ends it. */
    fun commit(): Board {
        placement?.result()?.let { sync(book.after(RouteCommit(board, it, numbers, random).board())) }
        stop()
        return board
    }

    /** Ends the route and drops it. */
    fun stop() {
        if (placement == null) return
        placement = null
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
        world.largestClearance = maxOf(world.largestClearance, BoardWorld.largestClearance(book) + BoardRoutingRules.LENIENCY)
    }
}
