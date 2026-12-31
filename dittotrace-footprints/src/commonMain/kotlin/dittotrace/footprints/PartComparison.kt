package dittotrace.footprints

import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.rotated
import dittotrace.model.Uuid
import kotlin.math.abs

/** How a pad differs from the one that the dimensions of a part ask for. */
data class PadDifference(
    val number: String,
    /** The pad of the footprint, null where there is none with this number. */
    val pad: Uuid?,
    /** The place and the size that the pad should have, null where the part has no such pin. */
    val at: Point?,
    val size: Point?,
    /** How far off the pad is, and by how much larger it is than it should be. */
    val off: Point = Point.ZERO,
    val larger: Point = Point.ZERO,
)

/** A footprint against the dimensions of a part. */
data class PartComparison(
    /** By how many quarters against the clock the footprint is turned from the way that KiCad's libraries have it. */
    val quarters: Int,
    val differences: List<PadDifference>,
) {
    val isSame: Boolean get() = differences.isEmpty()
}

/**
 * Compares the pads of [footprint] with those that this part gets, whichever way it is turned and wherever its origin is. Differences of
 * up to [tolerance] do not count.
 */
fun PartShape.comparedWith(footprint: Footprint, wish: FootprintWish = FootprintWish(), tolerance: Int = USUAL_TOLERANCE): PartComparison {
    val ideal = footprint(wish)
    val wanted = ideal.pads.filter(Pad::isForPin).groupBy { it.number }
    val present = footprint.pads.filter(Pad::isForPin).groupBy { it.number }
    val middle = footprint.padBox().center
    val ownMiddle = ideal.padBox().center
    return (0 until QUARTERS).map { quarters ->
        val angle = Angle.QUARTER * quarters.toDouble()
        fun Pad.place() = (at - ownMiddle).rotated(angle) + middle
        fun Pad.size() = sizeAsItLies().let { if (quarters % 2 == 0) it else Point(it.y, it.x) }
        val differences = (wanted.keys + present.keys).flatMap { number ->
            val left = present[number].orEmpty().toMutableList()
            val missed = wanted[number].orEmpty().mapNotNull { pad ->
                val nearest = left.minByOrNull { (it.at - pad.place()).length }
                    ?: return@mapNotNull PadDifference(number, null, pad.place(), pad.size())
                left -= nearest
                PadDifference(number, nearest.id, pad.place(), pad.size(), nearest.at - pad.place(), nearest.sizeAsItLies() - pad.size())
                    .takeUnless { it.off.isWithin(tolerance) && it.larger.isWithin(tolerance) }
            }
            missed + left.map { PadDifference(number, it.id, null, null) }
        }
        PartComparison(quarters, differences)
    }.minBy { comparison -> comparison.differences.sumOf { it.weight() } }
}

private val Pad.isForPin: Boolean get() = canHaveNumber && number.isNotEmpty() && role != Pad.Role.HEAT_SINK

private fun Point.isWithin(tolerance: Int) = abs(x) <= tolerance && abs(y) <= tolerance

/** Pads that are missing or too many weigh more than any that are off. */
private fun PadDifference.weight(): Double = if (pad == null || at == null) MISSING else 1.0 + off.length + larger.length

private const val MISSING = 1e9
private const val QUARTERS = 4
private const val USUAL_TOLERANCE = 50_000
