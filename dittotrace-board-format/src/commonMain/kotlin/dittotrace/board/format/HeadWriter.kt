package dittotrace.board.format

import dittotrace.board.Board
import dittotrace.board.BoardLayers
import dittotrace.board.BoardSetup
import dittotrace.board.DrillMark
import dittotrace.board.DrillSymbols
import dittotrace.board.Footprint
import dittotrace.board.StackLayer
import dittotrace.board.StackSheet
import dittotrace.board.Stackup
import dittotrace.board.Tolerance
import dittotrace.board.ViaFinish
import dittotrace.board.files.PLOT_DEFAULTS
import dittotrace.drawing.format.FileShelf
import dittotrace.drawing.format.carriedFiles
import dittotrace.drawing.format.paper
import dittotrace.drawing.format.titleBlock
import dittotrace.drawing.format.written
import dittotrace.geometry.Point
import dittotrace.model.EmbeddedFiles
import dittotrace.model.Layer
import dittotrace.yaml.LayerWords
import dittotrace.yaml.LineValues
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.flag
import dittotrace.yaml.write

/** Writes what a board says of itself as a whole. */
internal class HeadWriter(private val board: Board, private val files: FileShelf) {
    fun write(writer: YamlWriter) = with(writer) {
        layers(board.layers)
        board.setup.stackup?.let { if (it.layers.isNotEmpty()) stack(it) }
        setup(board.setup)
        paper(board.paper)
        titleBlock(board.titleBlock)
        section("text variables") { for (name in board.variables.keys.sorted()) text(name, board.variables.getValue(name)) }
        section("variants") { for ((name, description) in board.variants) text(name, description) }
        if (board.hasOldTeardrops) flag("old teardrops", true)
        carriedFiles(ownFiles(board), files)
    }

    private fun YamlWriter.layers(layers: BoardLayers) {
        texts("layers", wordsOf(layers.enabled))
        section("layer names") {
            for (layer in layers.names.keys.sorted()) {
                if (layers.name(layer) != BoardLayers.usualName(layer)) text(LayerWords.of(layer), layers.name(layer))
            }
        }
        section("layer uses") {
            for (layer in layers.uses.keys.sorted()) {
                val use = layers.use(layer)
                if (use != BoardLayers.Use.SIGNAL) text(LayerWords.of(layer), use.name.lowercase())
            }
        }
    }

    private fun YamlWriter.stack(stack: Stackup) {
        val types = Stackup.usual(board.layers.enabled).layers.associate { it.layer to it.typeName }
        val line = LineValues(SheetForm)
        list("stack", stack.layers) { layer ->
            item {
                text("layer", if (layer.layer == Layer.UNDEFINED) INSULATION else LayerWords.of(layer.layer))
                if (layer.typeName != types[layer.layer] || layer.layer == Layer.UNDEFINED) text("type", layer.typeName)
                sheet(line, layer.sheets.first(), StackLayer.usualSheet(layer.kind))
                list("more sheets", layer.sheets.drop(1)) { sheet -> item { sheet(line, sheet, StackSheet(thickness = -1)) } }
            }
        }
        if (stack.finish != Stackup(emptyList()).finish) text("finish", stack.finish)
        if (stack.edgeConnector != Stackup.EdgeConnector.NONE) text("edge connector", stack.edgeConnector.name.lowercase())
        if (stack.hasEdgePlating) flag("plated edges", true)
        if (stack.hasDielectricConstraints) flag("fixed insulation", true)
    }

    private fun YamlWriter.sheet(line: LineValues, sheet: StackSheet, usual: StackSheet) {
        line.clear()
        line.say(SheetForm.thickness, sheet.thickness, usual.thickness)
        line.say(SheetForm.isLocked, sheet.isThicknessLocked)
        line.say(SheetForm.epsilon, sheet.epsilon, usual.epsilon)
        line.say(SheetForm.lossTangent, sheet.lossTangent, usual.lossTangent)
        line.say(SheetForm.frequency, sheet.frequency, usual.frequency)
        line.say(SheetForm.model, sheet.model, usual.model)
        written("sheet", line)
        if (sheet.material != usual.material) text("material", sheet.material)
        if (sheet.color != usual.color) text("color", sheet.color)
    }

    private fun YamlWriter.setup(setup: BoardSetup) {
        line("thickness") { length(setup.thickness) }
        val mask = LineValues(MaskForm)
        mask.say(MaskForm.expansion, setup.maskExpansion, 0)
        mask.say(MaskForm.minWidth, setup.minMaskWidth, 0)
        mask.say(MaskForm.allowsBridges, setup.allowsMaskBridges)
        written("mask", mask)
        val paste = LineValues(PasteForm)
        paste.say(PasteForm.margin, setup.pasteMargin, 0)
        paste.say(PasteForm.ratio, setup.pasteMarginRatio, 0.0)
        written("paste", paste)
        written("vias", valuesOf(setup.vias))
        if (setup.origin != Point.ZERO) line("drill origin") { point(setup.origin) }
        if (setup.gridOrigin != Point.ZERO) line("grid origin") { point(setup.gridOrigin) }
        section(HATCH_STARTS) {
            for (layer in setup.hatchOffsets.keys.sorted()) line(LayerWords.of(layer)) { point(setup.hatchOffsets.getValue(layer)) }
        }
        drillMarks(setup.drillSymbols)
        section("kicad settings") {
            for (key in setup.plotting.keys.sorted()) setup.plotting.getValue(key).let { if (it != PLOT_DEFAULTS[key]) text(key, it) }
        }
    }

    private fun valuesOf(vias: ViaFinish): LineValues {
        val values = LineValues(ViaFinishForm)
        values.say(ViaFinishForm.masks, vias.hasFrontMask to vias.hasBackMask, true to true)
        values.say(ViaFinishForm.covers, vias.isFrontCovered to vias.isBackCovered, false to false)
        values.say(ViaFinishForm.plugs, vias.isFrontPlugged to vias.isBackPlugged, false to false)
        values.say(ViaFinishForm.isFilled, vias.isFilled)
        values.say(ViaFinishForm.isCapped, vias.isCapped)
        return values
    }

    private fun YamlWriter.drillMarks(marks: DrillSymbols) = section("drill marks") {
        val usual = DrillSymbols()
        if (marks.name.isNotEmpty()) text("name", marks.name)
        if (marks.groupedBy != usual.groupedBy) {
            texts("alike in", marks.groupedBy.sorted().map { it.name.lowercase().replace('_', ' ') }, isKeptEmpty = true)
        }
        val line = LineValues(DrillMarkForm)
        line.say(DrillMarkForm.policy, marks.policy, usual.policy)
        line.say(DrillMarkForm.size, marks.size, usual.size)
        line.say(DrillMarkForm.lineWidth, marks.lineWidth, usual.lineWidth)
        line.say(DrillMarkForm.changesMarks, !marks.keepsMarks)
        line[DrillMarkForm.platedTolerance] = marks.platedTolerance?.pair()
        line[DrillMarkForm.unplatedTolerance] = marks.unplatedTolerance?.pair()
        written("look", line)
        section("tolerances") {
            for (key in marks.sizeTolerances.keys.sorted()) {
                val form = HOLE_TOLERANCES.first { it.isPlated == key.isPlated }
                val tolerance = marks.sizeTolerances.getValue(key)
                val values = LineValues(form)
                values[form.diameter] = key.diameter
                values[form.plus] = tolerance.plus
                values[form.minus] = tolerance.minus
                lineItem { write(values) }
            }
        }
        list("marks", marks.marks.keys.sorted()) { key -> item { mark(key, marks.marks.getValue(key)) } }
    }

    private fun Tolerance.pair() = plus to minus

    private fun YamlWriter.mark(key: String, mark: DrillMark) {
        text("mark", key)
        when (val sign = mark.sign) {
            is DrillMark.Shape -> line("shape") { whole(sign.number.toLong()) }
            is DrillMark.Letter -> text("letter", sign.text)
            DrillMark.SizeText -> flag("size as text", true)
        }
        if (mark.description.isNotEmpty()) text("description", mark.description)
    }

    companion object {
        /** The files that the board carries itself, and not for a footprint, whose file has them. */
        fun ownFiles(board: Board): EmbeddedFiles {
            val ofParts = HashSet<String>()
            board.items.forEach { _, item -> if (item is Footprint) ofParts += item.embedded.files.keys }
            return board.embedded.copy(files = board.embedded.files - ofParts)
        }
    }
}
