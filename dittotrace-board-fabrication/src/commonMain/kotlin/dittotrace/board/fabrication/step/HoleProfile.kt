package dittotrace.board.fabrication.step

import dittotrace.step.Ring
import kotlin.math.abs

/** A tool that takes away all within its radius from [top] down to [bottom], which is not the same all the way for a cone. */
internal class Cut(val top: Double, val bottom: Double, val topRadius: Double, val bottomRadius: Double = topRadius) {
    fun radius(z: Double): Double = bottomRadius + (topRadius - bottomRadius) * (z - bottom) / (top - bottom)

    val slope: Double get() = (topRadius - bottomRadius) / (top - bottom)
}

/**
 * What [cuts] on one axis leave of a body from [top] to [bottom]: the walls of the hole, or of several where some of the body between
 * them stays whole. At each height the widest cut counts.
 */
internal fun profiles(cuts: List<Cut>, top: Double, bottom: Double): List<List<Ring>> {
    val steps = heights(cuts, top, bottom)
    val profiles = ArrayList<List<Ring>>()
    var rings = ArrayList<Ring>()
    fun finish() {
        if (rings.isNotEmpty()) profiles += rings
        rings = ArrayList()
    }
    for ((upper, lower) in steps.zipWithNext()) {
        val middle = (upper + lower) / 2
        val cut = cuts.filter { it.top > middle && it.bottom < middle }.maxByOrNull { it.radius(middle) }
        if (cut == null || cut.radius(middle) <= 0) {
            finish()
            continue
        }
        val high = Ring(upper, maxOf(cut.radius(upper), LEAST_RADIUS))
        val low = Ring(lower, maxOf(cut.radius(lower), LEAST_RADIUS))
        val last = rings.lastOrNull()
        when {
            last == null || abs(last.radius - high.radius) > SAME -> rings += high
            rings.size > 1 && isStraight(rings[rings.size - 2], last, low) -> rings.removeLast()
        }
        rings += low
    }
    finish()
    return profiles
}

/** Where something may change on the way down. */
internal fun heights(cuts: List<Cut>, top: Double, bottom: Double): List<Double> {
    val heights = ArrayList(listOf(top, bottom))
    for (cut in cuts) heights += listOf(cut.top, cut.bottom)
    for ((i, a) in cuts.withIndex()) {
        for (b in cuts.drop(i + 1)) {
            if (a.slope == b.slope) continue
            heights += a.bottom + (b.radius(a.bottom) - a.bottomRadius) / (a.slope - b.slope)
        }
    }
    val inside = heights.filter { it in bottom..top }.sortedDescending()
    return inside.filterIndexed { i, z -> i == 0 || inside[i - 1] - z > SAME }
}

private fun isStraight(a: Ring, b: Ring, c: Ring): Boolean =
    a.z - b.z > SAME && abs((a.radius - b.radius) * (b.z - c.z) - (b.radius - c.radius) * (a.z - b.z)) < SAME * SAME

private const val SAME = 1e-6

/** The tip of a cone ends in a circle this small. */
private const val LEAST_RADIUS = 1e-3
