package dittotrace.board.files

import dittotrace.board.Board
import dittotrace.board.BoardLayers
import dittotrace.board.DielectricModel
import dittotrace.board.DrillMark
import dittotrace.board.DrillSymbols
import dittotrace.board.StackLayer
import dittotrace.board.StackSheet
import dittotrace.board.Stackup
import dittotrace.board.Tolerance
import dittotrace.files.flag
import dittotrace.files.int
import dittotrace.files.text
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.copperStack
import dittotrace.model.displayOrder
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.int
import dittotrace.syntax.list

internal fun SyntaxWriter.layers(layers: BoardLayers) = list("layers") {
    fun entry(layer: Layer, use: String) = list(layer.id.toString()) {
        string(layer.fileName)
        word(use)
        layers.name(layer).let { if (it != layer.fileName) string(it) }
    }
    for (layer in layers.enabled.copperStack()) {
        entry(
            layer,
            layers.use(layer).let {
                if (it.isPlane) BoardLayers.Use.POWER else it
            }.name.lowercase(),
        )
    }
    for (layer in layers.enabled.nonCopper.displayOrder()) {
        val use = layers.use(layer)
        val isSided = use == BoardLayers.Use.FRONT || use == BoardLayers.Use.BACK
        entry(layer, if (layer.isUserDefined && isSided) use.name.lowercase() else "user")
    }
}

internal fun SyntaxWriter.setup(board: Board, frame: WriteFrame) = list("setup") {
    val setup = board.setup
    setup.stackup?.let { stackup(it, frame.isOlder) }
    lengths("pad_to_mask_clearance", setup.maskExpansion)
    if (setup.minMaskWidth != 0) lengths("solder_mask_min_width", setup.minMaskWidth)
    if (setup.pasteMargin != 0) lengths("pad_to_paste_clearance", setup.pasteMargin)
    if (setup.pasteMarginRatio != 0.0) number("pad_to_paste_clearance_ratio", setup.pasteMarginRatio)
    flag("allow_soldermask_bridges_in_footprints", setup.allowsMaskBridges)
    val vias = setup.vias
    sides("tenting", vias.hasFrontMask, vias.hasBackMask)
    sides("covering", vias.isFrontCovered, vias.isBackCovered)
    sides("plugging", vias.isFrontPlugged, vias.isBackPlugged)
    flag("capping", vias.isCapped)
    flag("filling", vias.isFilled)
    if (setup.hatchOffsets.isNotEmpty()) {
        list("zone_defaults") { for (layer in setup.hatchOffsets.keys.sorted()) hatchOffset(layer, setup.hatchOffsets.getValue(layer)) }
    }
    if (setup.origin != Point.ZERO) place("aux_axis_origin", setup.origin)
    if (setup.gridOrigin != Point.ZERO) place("grid_origin", setup.gridOrigin)
    if (setup.drillSymbols != DrillSymbols()) drillSymbols(setup.drillSymbols)
    plotting(setup.plotting, frame)
}

private fun isSpecified(text: String) = text.isNotEmpty() && !text.equals(StackLayer.NOT_SPECIFIED, ignoreCase = true)

private fun SyntaxWriter.stackup(stackup: Stackup, isOlder: Boolean) {
    if (stackup.layers.isEmpty()) return
    list("stackup") {
        for (layer in stackup.layers) {
            list("layer") {
                string(if (layer.layer == Layer.UNDEFINED) "dielectric ${layer.dielectric}" else layer.layer.fileName)
                text("type", layer.typeName)
                layer.sheets.forEachIndexed { i, sheet ->
                    if (i > 0) word("addsublayer")
                    val usual = if (i == 0) StackLayer.usualSheet(layer.kind) else StackSheet()
                    val hasMaterial = sheet(layer, sheet, usual)
                    if (layer.hasFrequency && !isOlder) frequency(sheet, usual, hasMaterial)
                }
            }
        }
        if (isSpecified(stackup.finish)) text("copper_finish", stackup.finish)
        flag("dielectric_constraints", stackup.hasDielectricConstraints)
        when (stackup.edgeConnector) {
            Stackup.EdgeConnector.NONE -> {}
            Stackup.EdgeConnector.PLAIN -> word("edge_connector", "yes")
            Stackup.EdgeConnector.BEVELLED -> word("edge_connector", "bevelled")
        }
        if (stackup.hasEdgePlating) flag("edge_plating", true)
    }
}

/** Writes what [sheet] says, and where its material is not known only what is not [usual]. Returns whether that is known. */
private fun SyntaxWriter.sheet(layer: StackLayer, sheet: StackSheet, usual: StackSheet): Boolean {
    if (layer.hasColor && isSpecified(sheet.color)) text("color", sheet.color)
    if (layer.hasThickness) {
        list("thickness") {
            length(sheet.thickness)
            if (layer.kind == StackLayer.Kind.DIELECTRIC && sheet.isThicknessLocked) word("locked")
        }
    }
    val hasMaterial = layer.hasMaterial && isSpecified(sheet.material)
    val saysNone = layer.hasMaterial && !hasMaterial && isSpecified(usual.material)
    if (hasMaterial || saysNone) text("material", if (saysNone) StackLayer.NOT_SPECIFIED else sheet.material)
    insulation(layer, sheet, usual, hasMaterial)
    return hasMaterial
}

private fun SyntaxWriter.insulation(layer: StackLayer, sheet: StackSheet, usual: StackSheet, hasMaterial: Boolean) {
    if (layer.hasEpsilon && (hasMaterial || sheet.epsilon != usual.epsilon)) number("epsilon_r", sheet.epsilon)
    if (layer.hasLossTangent && (hasMaterial || sheet.lossTangent != usual.lossTangent)) number("loss_tangent", sheet.lossTangent)
}

/** How what the insulation of a layer does to signals follows from their frequency. */
private fun SyntaxWriter.frequency(sheet: StackSheet, usual: StackSheet, hasMaterial: Boolean) {
    if (hasMaterial || sheet.frequency != usual.frequency) number("spec_frequency", sheet.frequency)
    if (hasMaterial || sheet.model != usual.model) {
        word("dielectric_model", if (sheet.model == DielectricModel.CONSTANT) "constant" else "djordjevic_sarkar")
    }
}

private fun SyntaxWriter.drillSymbols(symbols: DrillSymbols) = list("drill_symbol_profile") {
    if (symbols.name.isNotEmpty()) text("name", symbols.name)
    list("group_by") { symbols.groupedBy.sorted().forEach { word(it.name.lowercase()) } }
    word("default_marks", symbols.policy.name.lowercase())
    lengths("size", symbols.size)
    lengths("width", symbols.lineWidth)
    flag("freeze_assignments", symbols.keepsMarks)
    tolerances(symbols)
    for (key in symbols.marks.keys.sorted()) {
        val mark = symbols.marks.getValue(key)
        list("assignment") {
            text("key", key)
            list("mark") {
                when (val sign = mark.sign) {
                    is DrillMark.Shape -> {
                        word("shape")
                        int(sign.number)
                    }
                    is DrillMark.Letter -> {
                        word("letter")
                        string(sign.text)
                    }
                    DrillMark.SizeText -> word("size_text")
                }
            }
            if (mark.description.isNotEmpty()) text("descr", mark.description)
        }
    }
}

private fun SyntaxWriter.tolerances(symbols: DrillSymbols) {
    if (!symbols.hasTolerances) return
    fun plus(name: String, tolerance: Tolerance?) = tolerance?.let { lengths(name, it.plus, it.minus) }
    list("tolerance") {
        plus("plated", symbols.platedTolerance)
        plus("non_plated", symbols.unplatedTolerance)
        for (key in symbols.sizeTolerances.keys.sorted()) {
            val tolerance = symbols.sizeTolerances.getValue(key)
            list("drill") {
                word(if (key.isPlated) "plated" else "non_plated")
                length(key.diameter)
                length(tolerance.plus)
                length(tolerance.minus)
            }
        }
    }
}
