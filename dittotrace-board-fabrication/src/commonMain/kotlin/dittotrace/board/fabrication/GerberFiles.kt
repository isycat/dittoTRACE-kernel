package dittotrace.board.fabrication

import dittotrace.board.rules.RuleBook
import dittotrace.geometry.Point
import dittotrace.gerber.GerberWriter
import dittotrace.gerber.ItemAttributes
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.displayOrder
import dittotrace.work.mapInParallel

/** Which layers of a board to make Gerber files of, and how. */
data class GerberOptions(
    /** Null for all layers that the board has. */
    val layers: LayerSet? = null,
    /** Layers that are drawn into the file of every other, such as the outline of the board. */
    val onAllLayers: List<Layer> = emptyList(),
    val plot: PlotOptions = PlotOptions(),
    /** Whether each layer has a file ending of its own, as `.gtl`, and not `.gbr`. */
    val hasOldExtensions: Boolean = false,
    val hasJobFile: Boolean = true,
)

/** The Gerber file of each layer of the board of [book], and the job file that says what they are. */
fun gerberFiles(book: RuleBook, options: GerberOptions, stamp: ExportStamp): List<ExportedFile> {
    val board = book.facts.board
    val name = book.facts.view.texts.project.name
    val layers = ((options.layers ?: board.layers.enabled) and board.layers.enabled).displayOrder()
    val names = layers.map { fileName(name, board.layers.name(it), if (options.hasOldExtensions) oldExtension(it) else "gbr") }
    val header = headerAttributes(book.facts, stamp)
    val files = mapInParallel(layers.size) { i ->
        val content = gerberFile(book, listOf(layers[i]) + (options.onAllLayers - layers[i]), options.plot, header, stamp.remark())
        ExportedFile(names[i], content)
    }
    if (!options.hasJobFile) return files
    return files + ExportedFile(fileName(name, "job", "gbrjob"), JobFile(book, stamp).text(layers.zip(names)))
}

/** One file with all of [layers], which is that of the first. */
private fun gerberFile(book: RuleBook, layers: List<Layer>, options: PlotOptions, header: List<String>, remark: String): ByteArray {
    val board = book.facts.board
    val writer = GerberWriter(options.format, if (options.isFromOrigin) board.setup.origin else Point.ZERO)
    for (layer in layers) drawLayer(LayerDesk(book, layer, options, writer))
    val attributes = listOfNotNull(
        "TF.FileFunction," + fileFunction(layers.first(), board.layers.copperCount),
        polarity(layers.first())?.let { "TF.FilePolarity,$it" },
    )
    return writer.file(header + attributes, remark)
}

/** Draws all that is on the layer of [desk]. */
internal fun drawLayer(desk: LayerDesk) {
    if (desk.layer.isSolderMask) return drawMask(desk)
    LayerPlot(desk).draw()
    val mask = when (desk.layer) {
        Layer.FRONT_SILK -> Layer.FRONT_MASK
        Layer.BACK_SILK -> Layer.BACK_MASK
        else -> return
    }
    if (!desk.options.keepsSilkOffOpenings) return
    desk.writer.polarity(isDark = false)
    drawMask(LayerDesk(desk.book, mask, desk.options, desk.writer))
    desk.writer.polarity(isDark = true)
}

private fun drawMask(desk: LayerDesk) {
    if (desk.facts.board.setup.minMaskWidth == 0) return LayerPlot(desk).draw()
    desk.shapes.fill(MaskArea(desk).area(), ItemAttributes.NONE)
    desk.writer.endGroup()
}
