package dittotrace.routing

/** A via from the front to the back, for boards that say nothing else. */
private val USUAL_VIA = ViaForm(listOf(600_000), 250_000, LayerRange.of(0, 1))

/** How wide new tracks are, and how new vias are made. */
data class RouteSizes(
    val trackWidth: Int = 155_000,
    /** Whether the width was chosen, and does not come from the track that the route starts at. */
    val isTrackWidthChosen: Boolean = true,
    val leastTrackWidth: Int = 0,
    val via: ViaForm = USUAL_VIA,
    val pairWidth: Int = 125_000,
    val pairGap: Int = 180_000,
    /** The gap between the vias of a pair, or null for [pairGap]. */
    val pairViaGap: Int? = null,
    val clearance: Int = 0,
    val leastClearance: Int = 0,
    val holeToHole: Int = 0,
    val pairHoleToHole: Int = 0,
    val pairCopperToHole: Int = 0,
) {
    /** The gap between the copper of the vias of a pair that keeps their holes apart too. */
    val neededPairViaGap: Int get() {
        val ring = (via.diameters.first() - via.drill) / 2
        return maxOf(pairViaGap ?: pairGap, pairHoleToHole - 2 * ring, pairCopperToHole - ring)
    }
}
