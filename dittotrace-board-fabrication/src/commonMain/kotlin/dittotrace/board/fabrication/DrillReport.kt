package dittotrace.board.fabrication

import dittotrace.model.LayerSet
import dittotrace.model.displayOrder
import dittotrace.syntax.formatPlaces

/** A text that lists the drill files, and the tools and numbers of holes in each. */
internal fun drillReport(desk: DrillDesk): ExportedFile = ExportedFile(desk.name + "-drill.rpt", DrillReport(desk).text())

private class DrillReport(private val desk: DrillDesk) {
    private val out = StringBuilder()
    private val layers = desk.facts.board.layers

    fun text(): String {
        val file = desk.facts.view.texts.project.file.replace('\\', '/').substringAfterLast('/')
        out.append("Drill report for $file\nCreated on ${desk.stamp.time}\n\nCopper Layer Stackup:\n$LINE")
        for ((i, layer) in (layers.enabled and LayerSet.ALL_COPPER).displayOrder().withIndex()) {
            out.append("    L${(i + 1).toString().padEnd(2)}:  ${layers.name(layer).padEnd(NAME_WIDTH)} ${layerWord(layer)}\n")
        }
        out.append("\n\n")
        for (set in desk.sets) if (set.plating != Plating.BARE) describe(set)
        val bare = desk.sets.last()
        if (desk.isMerged) out.append("Not plated through holes are merged with plated holes\n") else open(bare)
        out.append("    unplated through holes:\n").append(LINE)
        val all = if (desk.isMerged) desk.sets.first() else bare
        out.append("    Total unplated holes count ${list(all.tools) { !it.isPlated }}\n")
        return out.toString()
    }

    private fun open(set: DrillDesk.Set) {
        val ending = if (desk.options.excellon != null) ".drl" else "-drl.gbr"
        out.append("Drill file '${desk.fileName(set.span, set.plating)}$ending' contains\n")
    }

    private fun describe(set: DrillDesk.Set) {
        val span = set.span
        open(set)
        when {
            span.isWidening -> out.append("    backdrill span: '${layers.name(span.first)}' to '${layers.name(span.last)}':\n")
            span.isThrough -> out.append("    plated through holes:\n")
            else -> {
                val kind = if (drillFunction(span, set.plating, desk.copperLayers).endsWith("Buried")) "buried" else "blind"
                out.append("    holes connecting layer pair: '${layers.name(span.top)} and ${layers.name(span.bottom)}' ($kind vias):\n")
            }
        }
        out.append(LINE)
        val count = list(set.tools) { it.isPlated || span.isWidening }
        out.append("    Total ${if (span.isWidening) "backdrilled" else "plated"} holes count $count\n\n\n")
    }

    /** Lists those of [tools] that are [wanted], and returns how many holes they make. */
    private fun list(tools: List<DrillTool>, wanted: (DrillTool) -> Boolean): Int {
        var count = 0
        tools.forEachIndexed { i, tool ->
            if (!wanted(tool)) return@forEachIndexed
            val millimetres = formatPlaces(tool.diameter / NANOMETRES, 3)
            val inches = formatPlaces(tool.diameter * THOUSANDTH / MIL, 4)
            out.append("    T${i + 1}  ${millimetres}mm  $inches\"  ${numbers(tool)}\n")
            count += tool.holes.size
        }
        out.append('\n')
        return count
    }

    private fun numbers(tool: DrillTool): String {
        val holes = if (tool.holes.size == 1) "1 hole" else "${tool.holes.size} holes"
        val slots = when (tool.slots) {
            0 -> holes
            1 -> "$holes)  (with 1 slot"
            else -> "$holes)  (with ${tool.slots} slots"
        }
        val kind = when (tool.kind) {
            HoleKind.CASTELLATED -> ", castellated"
            HoleKind.PRESS_FIT -> ", press-fit"
            else -> ""
        }
        return "($slots$kind)"
    }

    private companion object {
        const val LINE = "    =============================================================\n"
        const val NAME_WIDTH = 25
        const val NANOMETRES = 1e6
        const val THOUSANDTH = 0.001
        const val MIL = 25_400.0
    }
}
