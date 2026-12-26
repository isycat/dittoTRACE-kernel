package dittotrace.routing

import dittotrace.geometry.Point
import dittotrace.geometry.distanceTo

/**
 * Routes a single track that is narrow only where it leaves its first pad and comes to its last, if it is too wide for them. In between
 * a [LinePlacer] does the work.
 */
internal class NeckPlacer(private val board: World, private var settings: RoutingSettings, private var sizes: RouteSizes) : Placement {
    private var track = LinePlacer(board, settings, sizes)
    private var startItem: RoutedItem? = null
    private var necks: List<Neck> = emptyList()

    /** The narrow piece at the start. It can still be another while nothing is fixed. */
    private var first: Neck? = null
    private var last: Neck? = null
    private var finished: World? = null

    override var start: Point = Point.ZERO
        private set
    override val end: Point get() = last?.from ?: track.end
    override var layer: Int = 0
        private set
    override val nets: List<Int> get() = track.nets
    override val traces: List<Line> get() = track.traces + listOfNotNull(last?.line())
    override val world: World get() = track.world
    override val hasFixed: Boolean get() = track.hasFixed
    override var placesVia: Boolean
        get() = track.placesVia
        set(value) {
            track.placesVia = value
        }

    override fun result(): World? = finished ?: track.result()

    override fun start(at: Point, item: RoutedItem?): Boolean {
        start = at
        startItem = item
        necks = (item as? Solid)?.let { board.necksAt(it, layer, sizes.trackWidth, sizes.leastTrackWidth) }.orEmpty()
        return begin(necks.firstOrNull())
    }

    /** Starts the wide track after [neck], or where the route starts if that is null. */
    private fun begin(neck: Neck?): Boolean {
        first = neck
        last = null
        finished = null
        val hasVia = track.placesVia
        val base = if (neck == null) board else board.branch().also { it.add(neck.line()) }
        track = LinePlacer(base, settings, sizes)
        track.switchLayer(layer)
        val item = if (neck == null) startItem else base.at(neck.end).firstOrNull { it is RoutedSegment && it.net == neck.net }
        return track.start(neck?.end ?: start, item).also { track.placesVia = hasVia }
    }

    override fun move(to: Point, end: RoutedItem?): Boolean {
        last = null
        val goals = if (end is Solid && isGoal(end)) board.necksAt(end, layer, sizes.trackWidth, sizes.leastTrackWidth) else emptyList()
        if (!track.hasFixed) {
            val best = necks.minByOrNull { it.length + it.end.distanceTo(to) }
            if (best !== first) begin(best)
        }
        for (goal in goals.sortedBy { it.length + it.end.distanceTo(track.start) }.take(MOST_TRIED)) {
            track.move(goal.end, null)
            if (track.end != goal.end || track.world.firstObstacle(goal.line()) != null) continue
            last = goal
            return true
        }
        return track.move(to, end)
    }

    private fun isGoal(end: Solid): Boolean =
        end !== startItem && end.net > 0 && end.net == track.nets.first() && layer in end.layers && !placesVia

    override fun fix(at: Point, end: RoutedItem?, isLast: Boolean): Boolean {
        val neck = last ?: return track.fix(at, end, isLast)
        if (!track.fix(neck.end, null, isLast = true)) return false
        finished = track.result()?.branch()?.also { it.add(neck.line()) }
        return true
    }

    override fun undo(): Point? {
        finished = null
        last = null
        return track.undo()
    }

    override fun switchLayer(layer: Int): Boolean {
        val isPossible = track.switchLayer(layer)
        if (!isPossible || this.layer == layer) return isPossible
        this.layer = layer
        if (!track.hasFixed && startItem != null) return start(start, startItem)
        return true
    }

    override fun change(settings: RoutingSettings) {
        this.settings = settings
        track.change(settings)
    }

    override fun flipPosture() = track.flipPosture()

    override fun resize(sizes: RouteSizes) {
        this.sizes = sizes
        if (track.hasFixed) track.resize(sizes) else start(start, startItem)
    }

    private companion object {
        const val MOST_TRIED = 3
    }
}
