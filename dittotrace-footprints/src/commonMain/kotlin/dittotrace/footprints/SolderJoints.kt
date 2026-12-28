package dittotrace.footprints

import kotlin.math.round
import kotlin.math.sqrt

/** By how much a pad goes on past the contact of the part: at its tip, at its heel and at each side, all in millimetres, and the margin around. */
internal class Fillets(val toe: Double, val heel: Double, val side: Double, val courtyard: Double)

/** The solder joints that IPC-7351B asks for with one kind of contact. Pads are rounded to [grid]. */
internal class Joint private constructor(
    private val least: Fillets,
    private val nominal: Fillets,
    private val most: Fillets,
    val grid: Double = 0.05,
) {
    operator fun get(density: Density): Fillets = when (density) {
        Density.LEAST -> least
        Density.NOMINAL -> nominal
        Density.MOST -> most
    }

    companion object {
        val WIDE_GULL_WING = Joint(Fillets(0.15, 0.25, 0.01, 0.1), Fillets(0.35, 0.35, 0.03, 0.25), Fillets(0.55, 0.45, 0.05, 0.5))
        val FINE_GULL_WING = Joint(Fillets(0.15, 0.25, -0.04, 0.1), Fillets(0.35, 0.35, -0.02, 0.25), Fillets(0.55, 0.45, 0.01, 0.5))
        val J = Joint(Fillets(-0.1, 0.15, 0.01, 0.1), Fillets(0.0, 0.35, 0.03, 0.25), Fillets(0.1, 0.55, 0.05, 0.5))
        val NO_LEAD = Joint(Fillets(0.2, 0.0, -0.04, 0.1), Fillets(0.3, 0.0, -0.04, 0.25), Fillets(0.4, 0.0, -0.04, 0.5))
        val PULLED_BACK = Joint(Fillets(-0.05, -0.05, -0.05, 0.1), Fillets(0.0, 0.0, 0.0, 0.25), Fillets(0.05, 0.05, 0.05, 0.5))
        val FLAT = Joint(Fillets(0.1, 0.0, 0.0, 0.1), Fillets(0.2, 0.0, 0.0, 0.15), Fillets(0.3, 0.0, 0.05, 0.2))
        val SMALL_CHIP = Joint(Fillets(0.1, 0.0, -0.05, 0.1), Fillets(0.2, 0.0, 0.0, 0.15), Fillets(0.3, 0.0, 0.05, 0.2), grid = 0.02)
        val CHIP = Joint(Fillets(0.15, 0.0, -0.05, 0.1), Fillets(0.35, 0.0, 0.0, 0.25), Fillets(0.55, 0.0, 0.05, 0.5))
    }
}

/** How exactly boards are made, and parts put on them, in millimetres. */
private const val MAKING = 0.1
private const val PLACING = 0.05

/** A length in millimetres. [spread] is how much it is likely to vary: less than from [least] to [most] where it is a sum of others. */
internal class Tolerance(val least: Double, val most: Double, val spread: Double = most - least) {
    constructor(measure: Measure) : this(measure.least / MM, measure.most / MM)

    private val unlikely = (most - least - spread) / 2

    /** What is left between two of [length] that go in from both ends of this. */
    fun without(length: Tolerance): Tolerance {
        val twice = length.spread * sqrt(2.0)
        return Tolerance(
            least - 2 * length.most,
            most - 2 * length.least,
            sqrt(spread * spread + twice * twice).coerceAtMost(allSpread(length)),
        )
    }

    private fun allSpread(length: Tolerance) = most - least + 2 * (length.most - length.least)

    private fun play() = sqrt(spread * spread + MAKING * MAKING + PLACING * PLACING)

    /** The size of copper that goes past this by [goal] on both sides. */
    fun grown(goal: Double, grid: Double): Double = (least + unlikely + 2 * goal + play()).onGrid(grid)

    /** The gap between copper that goes past this gap by [goal] on both sides. */
    fun narrowed(goal: Double, grid: Double): Double = (most - unlikely - 2 * goal - play()).onGrid(grid)
}

/** Halves go to the even number, as in KiCad's own generators. */
private fun Double.onGrid(grid: Double): Double = round(this / grid) * grid

internal const val MM: Double = 1e6
