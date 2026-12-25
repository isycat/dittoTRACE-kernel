package dittotrace.routing

import dittotrace.geometry.Point
import dittotrace.model.Layer

/** What a rule can say about routed things. */
enum class RoutingConstraint {
    CLEARANCE,
    PAIR_GAP,
    LENGTH,
    WIDTH,
    VIA_DIAMETER,
    VIA_HOLE,
    HOLE_CLEARANCE,
    EDGE_CLEARANCE,
    HOLE_TO_HOLE,
    PAIR_SKEW,
    MOST_UNCOUPLED,
    PHYSICAL_CLEARANCE,
    PHYSICAL_HOLE_CLEARANCE,
}

/** What a rule allows. Lengths are times where [isTime]. */
data class RoutingLimits(
    val least: Int? = null,
    val preferred: Int? = null,
    val most: Int? = null,
    val isAllowed: Boolean = true,
    val isTime: Boolean = false,
    val rule: String = "",
)

/** The two nets of a differential pair, where the thing that was asked about has one of them. */
data class NetPair(val positive: Int, val negative: Int)

/** Whether an area lets a thing be in it. */
enum class Keepout {
    /** The one is not an area that keeps the other out. */
    NONE,

    /** The area is one that things of its kind may be in. */
    ALLOWS,

    FORBIDS,
}

/** What the router asks about the nets of a board. */
interface NetRelations {
    /** The net that is the other one of the differential pair of [net]. */
    fun coupledNet(net: Int): Int? = null

    /** 1 or -1 for the positive and negative net of a pair, 0 for others. */
    fun polarity(net: Int): Int = 0

    fun pairOf(item: RoutedItem): NetPair? = null

    fun netName(net: Int): String = ""

    fun isInNetTie(item: RoutedItem): Boolean = false

    /** Whether [item] may touch [other] at [place], because both belong to a net tie. */
    fun isAllowedByNetTie(item: RoutedItem, place: Point, other: RoutedItem): Boolean = false
}

/** What the router asks about the rules of a board. */
interface RoutingRules : NetRelations {
    /** How far apart two things have to be, or -1 where it does not matter. With [isLenient] a hair less, against rounding. */
    fun clearance(a: RoutedItem, b: RoutedItem, isLenient: Boolean): Int

    /** Whether rules ask for distances between things of one net too. */
    val hasPhysicalRules: Boolean get() = false

    fun isDrilled(item: RoutedItem): Boolean = false

    fun keepout(area: RoutedItem, item: RoutedItem): Keepout = Keepout.NONE

    /** Whether [item] has copper on one of [layers]: pads and vias can be without rings where nothing joins them. */
    fun hasCopper(item: RoutedItem, layers: LayerRange): Boolean = true

    fun limits(constraint: RoutingConstraint, a: RoutedItem?, b: RoutedItem?, layer: Int): RoutingLimits? = null

    /** Whether a zone of the net of [item] is filled over it. */
    fun touchesZone(item: RoutedItem): Boolean = false

    /** Those of [others] that nothing on the board but tracks, such as a zone, joins to one of [joined]. */
    fun withoutJoined(joined: List<RoutedItem>, others: List<RoutedItem>): List<RoutedItem> = others

    /** The layer of the board that is the copper layer [layer], counted from 0 at the front. */
    fun boardLayer(layer: Int): Layer = if (layer == 0) Layer.FRONT_COPPER else Layer.BACK_COPPER

    /** How much less than the clearance [clearance] gives where it is lenient. */
    val leniency: Int get() = 0
}
