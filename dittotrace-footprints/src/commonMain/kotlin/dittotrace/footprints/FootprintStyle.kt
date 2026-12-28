package dittotrace.footprints

/** How footprints are drawn. The usual values are those of KiCad's own libraries. */
data class FootprintStyle(
    val silkWidth: Int = 120_000,
    /** How far lines on the silk stay away from pads, and from the body of the part, by their middle. */
    val silkGap: Int = 200_000,
    val silkOffset: Int = 110_000,
    /** Pieces of silk shorter than this are left out. */
    val leastSilk: Int = 200_000,
    val fabricationWidth: Int = 100_000,
    val courtyardWidth: Int = 50_000,
    val textSize: Int = 1_000_000,
    val textWidth: Int = 150_000,
    /** Lines are put on a grid of this size. */
    val grid: Int = 10_000,
    /** The corners of pads are round: by this part of the shorter side, up to [largestCorner]. */
    val cornerRatio: Double = 0.25,
    val largestCorner: Int = 250_000,
) {
    companion object {
        val USUAL: FootprintStyle = FootprintStyle()
    }
}

/** What a footprint for a part is to be like. */
data class FootprintWish(
    /** Null for the name that KiCad's libraries would give it. */
    val name: String? = null,
    val density: Density = Density.NOMINAL,
    val style: FootprintStyle = FootprintStyle.USUAL,
    val description: String = "",
)
