package dittotrace.routing

import dittotrace.geometry.Direction
import dittotrace.geometry.Point
import dittotrace.geometry.Segment

/** Something that is routed or tuned step by step: it is started, moved with the pointer, and fixed. */
interface Placement {
    /** Starts at [at], on [item]. Whether that is possible. */
    fun start(at: Point, item: RoutedItem?): Boolean

    /** Goes to [to], where [end] is. */
    fun move(to: Point, end: RoutedItem?): Boolean

    /** Keeps what is routed so far. Whether the route is complete with that. */
    fun fix(at: Point, end: RoutedItem?, isLast: Boolean = false): Boolean

    /** Takes back what was fixed last, and gives where the route was. */
    fun undo(): Point? = null

    /** The world with all that was fixed, or null where nothing was. */
    fun result(): World?

    val hasFixed: Boolean get() = false
    val traces: List<Line>
    val start: Point
    val end: Point
    val nets: List<Int>
    val layer: Int

    /** The world with what is routed so far, but for the [traces]. */
    val world: World

    var placesVia: Boolean
        get() = false
        set(_) = Unit

    /** Goes on on [layer]. Whether that is possible. */
    fun switchLayer(layer: Int): Boolean = false

    /** Goes on the way that [settings] say, with the same way of the pointer. What was fixed stays. */
    fun change(settings: RoutingSettings) = Unit

    fun flipPosture() = Unit
    fun resize(sizes: RouteSizes) = Unit
}

/** The direction in which tracks start where nothing tells another. */
internal val RoutingSettings.firstDirection: Direction get() = if (startsDiagonal) Direction.NORTH_EAST else Direction.NORTH
