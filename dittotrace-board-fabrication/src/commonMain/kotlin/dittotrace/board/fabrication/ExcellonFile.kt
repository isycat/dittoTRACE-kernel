package dittotrace.board.fabrication

import dittotrace.board.HoleMouth
import dittotrace.geometry.Point
import dittotrace.maths.rounded
import dittotrace.syntax.formatPlaces

/** How numbers and slots are written in Excellon files. */
data class ExcellonFormat(
    val isMetric: Boolean = true,
    val zeros: Zeros = Zeros.DECIMAL,
    val isMirrored: Boolean = false,
    /** Whether comments are left out, for machines that do not know them. */
    val isMinimal: Boolean = false,
    /** Whether plated and bare holes are in one file. */
    val isMerged: Boolean = false,
    /** Whether slots are milled along a line, and not drilled as one slot with G85. */
    val millsSlots: Boolean = true,
) {
    /** With a point, or without it and with these zeros left out. */
    enum class Zeros { DECIMAL, NO_LEADING, NO_TRAILING, ALL }
}

internal fun excellonFiles(desk: DrillDesk, format: ExcellonFormat): List<ExportedFile> = desk.wanted.map { set ->
    ExportedFile(desk.fileName(set.span, set.plating) + ".drl", ExcellonFile(desk, format).text(set))
}

/** Writes one drill file in the Excellon format, which most drilling machines read. */
private class ExcellonFile(private val desk: DrillDesk, private val format: ExcellonFormat) {
    private val decimals = if (format.isMetric) METRIC_DECIMALS else INCH_DECIMALS
    private val wholes = if (format.isMetric) 3 else 2
    private val unit = if (format.isMetric) 1 / MILLIMETRE else THOUSANDTH / MIL
    private val out = StringBuilder()

    fun text(set: DrillDesk.Set): String {
        header(set)
        set.tools.forEachIndexed { i, tool -> describe(tool, i + 1) }
        out.append("%\nG90\nG05\n")
        // Slots come last, because the machine has to change over for them.
        for (isSlot in listOf(false, true)) {
            set.tools.forEachIndexed { i, tool ->
                val holes = tool.holes.filter { it.isSlot == isSlot }
                if (holes.isNotEmpty()) out.append("T${i + 1}\n")
                for (hole in holes) if (isSlot) slot(hole) else round(hole)
            }
        }
        out.append("M30\n")
        return out.toString()
    }

    private fun header(set: DrillDesk.Set) {
        val zeros = format.zeros
        out.append("M48\n")
        if (!format.isMinimal) {
            val stamp = desk.stamp
            val digits = if (zeros == ExcellonFormat.Zeros.DECIMAL) "-:-" else "$wholes:$decimals"
            out.append("; DRILL file ${stamp.application} ${stamp.version} date ${stamp.time}\n")
            out.append("; FORMAT={$digits/ absolute / ${if (format.isMetric) "metric" else "inch"} / ${ZERO_NAMES.getValue(zeros)}}\n")
            out.append("; #@! TF.CreationDate,${stamp.time}\n")
            out.append("; #@! TF.GenerationSoftware,${stamp.vendor},${stamp.application},${stamp.version}\n")
            out.append("; #@! ${drillFunction(set.span, set.plating, desk.copperLayers)}\n")
            out.append("FMAT,2\n")
        }
        out.append(if (format.isMetric) "METRIC" else "INCH")
        out.append(
            when (zeros) {
                ExcellonFormat.Zeros.NO_LEADING -> ",TZ\n"
                ExcellonFormat.Zeros.NO_TRAILING -> ",LZ\n"
                else -> "\n"
            },
        )
    }

    private fun describe(tool: DrillTool, number: Int) {
        if (!format.isMinimal) out.append("; #@! ${tool.kind.function.attribute}\n")
        out.append("T${number}C${formatPlaces(tool.diameter * unit, decimals)}\n")
        if (format.isMinimal) return
        if (tool.depths.isNotEmpty()) {
            val least = tool.depths.min()
            val most = tool.depths.max()
            out.append("; Backdrill stub ${depth(least)}${if (most == least) "" else " to " + depth(most)}, post-machining\n")
        } else if (tool.isMachined) {
            out.append("; Post-machining\n")
        }
    }

    private fun depth(depth: Int): String {
        val metric = formatPlaces(depth / MILLIMETRE, METRIC_DECIMALS)
        return "${metric}mm (${formatPlaces(depth / MILLIMETRE / MILLIMETRES_PER_INCH, INCH_DECIMALS)}\")"
    }

    private fun round(hole: Hole) {
        describeMouths(hole)
        out.append(place(hole.at)).append('\n')
    }

    private fun slot(hole: Hole) {
        if (hole.diameter == 0) return
        val way = hole.way()
        describeMouths(hole)
        if (format.millsSlots) {
            out.append("G00${place(way.a)}\nM15\nG01${place(way.b)}\nM16\nG05\n")
        } else {
            out.append("${place(way.a)}G85${place(way.b)}\nG05\n")
        }
    }

    private fun describeMouths(hole: Hole) {
        hole.frontMouth?.let { describe(it, "front") }
        hole.backMouth?.let { describe(it, "back") }
    }

    private fun describe(mouth: HoleMouth, side: String) {
        fun length(value: Int) = formatPlaces(value * unit, decimals) + if (format.isMetric) "mm" else "in"
        out.append("; Post-machining $side ${if (mouth.isCone) "countersink" else "counterbore"}")
        if (mouth.size > 0) out.append(" dia ${length(mouth.size)}")
        if (mouth.depth > 0) out.append(" depth ${length(mouth.depth)}")
        if (mouth.isCone && mouth.tenthDegrees > 0) {
            out.append(" angle ${formatPlaces(mouth.tenthDegrees / TENTHS, if (mouth.tenthDegrees % TENTHS == 0.0) 0 else 1)}deg")
        }
        out.append('\n')
    }

    private fun place(at: Point): String {
        val x = at.x - desk.origin.x
        val y = at.y - desk.origin.y
        return "X${coordinate(x * unit)}Y${coordinate((if (format.isMirrored) y else -y) * unit)}"
    }

    private fun coordinate(value: Double): String {
        if (format.zeros == ExcellonFormat.Zeros.DECIMAL) {
            val digits = formatPlaces(value, decimals).trimEnd('0')
            return if (digits.endsWith('.')) digits + "0" else digits
        }
        var scaled = value
        repeat(decimals) { scaled *= TENTHS }
        val number = scaled.rounded()
        if (format.zeros == ExcellonFormat.Zeros.NO_LEADING) return number.toString()
        val digits = number.toString().removePrefix("-").padStart(wholes + decimals, '0')
        val kept = if (format.zeros == ExcellonFormat.Zeros.ALL) digits else digits.trimEnd('0').ifEmpty { "0" }
        return if (number < 0) "-$kept" else kept
    }

    private companion object {
        const val METRIC_DECIMALS = 3
        const val INCH_DECIMALS = 4
        const val MILLIMETRE = 1e6
        const val MIL = 25_400.0
        const val THOUSANDTH = 0.001
        const val MILLIMETRES_PER_INCH = 25.4
        const val TENTHS = 10.0
        val ZERO_NAMES = mapOf(
            ExcellonFormat.Zeros.DECIMAL to "decimal",
            ExcellonFormat.Zeros.NO_LEADING to "suppress leading zeros",
            ExcellonFormat.Zeros.NO_TRAILING to "suppress trailing zeros",
            ExcellonFormat.Zeros.ALL to "keep zeros",
        )
    }
}
