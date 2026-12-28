package dittotrace.footprints

import dittotrace.geometry.Point
import dittotrace.maths.rounded
import kotlin.math.abs

/** Names for footprints, as the libraries of KiCad have them. */
internal object PartNames {
    /** The names of chips by their size in inches and in millimetres. */
    private val CHIPS = listOf(
        "01005" to "0402", "0201" to "0603", "0402" to "1005", "0603" to "1608", "0805" to "2012", "1008" to "2520", "1206" to "3216",
        "1210" to "3225", "1218" to "3246", "1806" to "4516", "1812" to "4532", "2010" to "5025", "2512" to "6332",
    )
    private const val NEAR = 250_000
    private const val TENTH = 100_000

    fun of(shape: PartShape, density: Density): String {
        val name = when (shape) {
            is ChipShape -> chip(shape)
            is SidedShape -> sided(shape)
            is GridShape -> shape.run {
                "$family-${rows * columns - absent.size}_${size()}_Layout${columns}x${rows}_P${steps(pitch)}mm"
            }
            is ThroughShape -> through(shape)
        }
        return name + when (density) {
            Density.LEAST -> "_L"
            Density.NOMINAL -> ""
            Density.MOST -> "_M"
        }
    }

    private fun chip(shape: ChipShape): String {
        val (inches, metric) = codeOf(shape) ?: return "${shape.family}_${shape.size()}"
        return "${shape.family}_${inches}_${metric}Metric"
    }

    private fun codeOf(shape: ChipShape): Pair<String, String>? = CHIPS.map { code ->
        val (length, width) = code.second.chunked(2).map { it.toInt() * TENTH }
        code to abs(length - shape.bodyX.usual) + abs(width - shape.bodyY.usual)
    }.filter { it.second <= NEAR }.minByOrNull { it.second }?.first

    private fun sided(shape: SidedShape): String = shape.run {
        val pins = 2 * (pinsAtSides + pinsAtEnds) - absent.size
        val exposed = exposed?.run { "_EP${short(size.x)}x${short(size.y)}mm" + if (vias != null) "_ThermalVias" else "" }
        "$family-$pins" + (if (exposed != null) "-1EP" else "") + "_${size()}_P${short(pitch)}mm" + exposed.orEmpty()
    }

    private fun through(shape: ThroughShape): String = shape.run {
        if (isCountedAround) {
            "$family-${columns * pinsInColumn}_W${short(columnPitch)}mm"
        } else {
            "${family}_${columns}x${pinsInColumn.toString().padStart(2, '0')}_P${short(pitch)}mm"
        }
    }

    fun description(shape: PartShape): String = shape.run {
        when (this) {
            is ChipShape -> "$family, ${size()}, pads as IPC-7351 has them"
            is SidedShape -> "$family, ${2 * (pinsAtSides + pinsAtEnds) - absent.size} pins, ${size()}, pitch ${short(pitch)}mm, " +
                "pads as IPC-7351 has them"
            is GridShape -> "$family, ${rows * columns - absent.size} balls, ${size()}, pitch ${steps(pitch)}mm"
            is ThroughShape -> "$family, ${columns * pinsInColumn} pins, pitch ${short(pitch)}mm"
        }
    }

    fun keywords(shape: PartShape): String = when (shape) {
        is ChipShape -> listOfNotNull(shape.family, codeOf(shape)?.first).joinToString(" ")
        else -> shape.family
    }

    private fun PartShape.size() = "${short(bodyX.usual)}x${short(bodyY.usual)}mm"

    private fun steps(pitch: Point) = if (pitch.x == pitch.y) short(pitch.x) else "${short(pitch.x)}x${short(pitch.y)}"

    /** [length] in millimetres with three decimals at most, and none that say nothing. */
    fun short(length: Int): String {
        val thousandths = (length / 1e3).rounded()
        val rest = (thousandths % PER_MILLIMETRE).toString().padStart(DECIMALS, '0').trimEnd('0')
        return "${thousandths / PER_MILLIMETRE}" + if (rest.isEmpty()) "" else ".$rest"
    }

    private const val PER_MILLIMETRE = 1_000
    private const val DECIMALS = 3
}
