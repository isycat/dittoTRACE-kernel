package dittotrace.routing

import dittotrace.geometry.Point

/** Something in the way of [head]. */
class Obstacle(
    val head: RoutedItem,
    val item: RoutedItem,
    val clearance: Int,
    /** Where a line first meets it, and how far along the line that is. */
    val at: Point = Point.ZERO,
    val distance: Int = 0,
    val widestFanout: Int = 0,
)

/** Obstacles in the order they were found, each once. */
class Obstacles : AbstractList<Obstacle>() {
    private val found = ArrayList<Obstacle>()
    private var firstOfSearch = 0

    override val size: Int get() = found.size
    override fun get(index: Int): Obstacle = found[index]

    internal fun startSearch() {
        firstOfSearch = found.size
    }

    internal fun add(head: RoutedItem, item: RoutedItem, clearance: Int) {
        for (i in firstOfSearch until found.size) if (found[i].head === head && found[i].item === item) return
        found += Obstacle(head, item, clearance)
    }
}

/** Which obstacles are looked for. */
class ObstacleSearch(
    val kinds: Int = Kinds.ANY,
    /** Whether things of one net do not hinder each other. */
    val ignoresOwnNet: Boolean = true,
    /** How much closer than the clearance two exact track pieces may be, for the rounding of hulls. */
    val hullTolerance: Int = 0,
    /** Ends the search when this many are found; -1 finds all. */
    val limit: Int = -1,
    val isLenient: Boolean = true,
    /** Whether the first, which is in the world, counts for the second. */
    val filter: ((RoutedItem, RoutedItem) -> Boolean)? = null,
    /** Another clearance than that of the rules, or -1 for that. */
    val clearance: ((RoutedItem, RoutedItem) -> Int)? = null,
    /** Whether [clearance] is also asked where the rules want none. */
    val overridesExempt: Boolean = false,
) {
    companion object {
        val ALL: ObstacleSearch = ObstacleSearch()

        fun first(kinds: Int = Kinds.ANY): ObstacleSearch = ObstacleSearch(kinds, limit = 1)
    }
}
