package dittotrace.board.files

import dittotrace.board.Board
import dittotrace.board.BoardSetup
import dittotrace.board.DielectricModel
import dittotrace.board.DrillSymbols
import dittotrace.board.Footprint
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.files.KicadFormat

/** A footprint as a version of KiCad can hold it, and what was [lost] of it on the way. */
class OlderFootprint(val footprint: Footprint, val lost: Set<FormatLoss>)

/** This without what the files of [format] cannot say. What can be drawn in another way there is. */
fun Footprint.limitedTo(format: KicadFormat): OlderFootprint {
    if (format == KicadFormat.KICAD_11) return OlderFootprint(this, emptySet())
    val lost = linkedSetOf<FormatLoss>()
    var footprint = Before11(lost).footprint(this)
    if (format < KicadFormat.KICAD_10) footprint = Before10(lost).footprint(footprint)
    return OlderFootprint(footprint, lost)
}

/** A board as a version of KiCad can hold it, and what was [lost] of it on the way. */
class OlderBoard(val board: Board, val lost: Set<FormatLoss>)

/** This without what the files of [format], which is not older than KiCad 10, cannot say. What can be drawn in another way there is. */
fun Board.limitedTo(format: KicadFormat): OlderBoard {
    require(format >= KicadFormat.KICAD_10) { "Boards are not written for KiCad 9" }
    if (format == KicadFormat.KICAD_11) return OlderBoard(this, emptySet())
    val lost = linkedSetOf<FormatLoss>()
    val before = Before11(lost)
    for (generator in all<Generator>()) {
        if (generator.type == Generator.TUNING_PATTERN) continue
        lost += FormatLoss.GENERATORS
        before.pieces.put(generator.id, generator.members)
    }
    val replaced = edited {
        items.forEach { handle, item ->
            val others = before.item(item)
            if (others.isEmpty() || (item is Generator && item.type != Generator.TUNING_PATTERN)) return@forEach remove(handle)
            set(handle, others[0])
            for (other in others.drop(1)) add(other)
        }
    }
    val grouped = replaced.edited {
        replaced.items.forEach { handle, item ->
            when (item) {
                is Group -> set(handle, item.copy(members = before.pieces.of(item.members), properties = emptyMap()))
                is Generator -> set(handle, item.copy(members = before.pieces.of(item.members), properties = emptyMap()))
                else -> {}
            }
        }
    }
    nets.table.forEach { _, net -> if (net.isInChain) lost += FormatLoss.NET_CHAINS }
    return OlderBoard(grouped.copy(setup = setup.before11(lost)), lost)
}

private fun BoardSetup.before11(lost: MutableSet<FormatLoss>): BoardSetup {
    if (drillSymbols != DrillSymbols()) lost += FormatLoss.DRILL_SYMBOLS
    val layers = stackup?.layers.orEmpty().map { layer ->
        if (layer.sheets.any { it.model != DielectricModel.CONSTANT }) lost += FormatLoss.DIELECTRIC_MODELS
        layer.copy(sheets = layer.sheets.map { it.copy(model = DielectricModel.CONSTANT) })
    }
    return copy(stackup = stackup?.copy(layers = layers), drillSymbols = DrillSymbols())
}
