package dittotrace.board.fabrication

import dittotrace.board.rules.RuleBook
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
    val set = GerberSet(book, options, stamp)
    return mapInParallel(set.layers.size, set::file) + listOfNotNull(set.jobFile())
}

/** The Gerber files that [options] ask for, to be made one by one. Several threads can do so at once. */
class GerberSet(private val book: RuleBook, private val options: GerberOptions, private val stamp: ExportStamp) {
    private val board = book.facts.board
    private val project = book.facts.view.texts.project.name
    private val origin = options.plot.start.on(board)
    private val header = headerAttributes(book.facts, stamp, origin)

    /** The layers with a file each, in the order of the files. */
    val layers: List<Layer> = ((options.layers ?: board.layers.enabled) and board.layers.enabled).displayOrder()

    /** The names of the files of [layers]. */
    val names: List<String> =
        layers.map { fileName(project, board.layers.name(it), if (options.hasOldExtensions) oldExtension(it) else "gbr") }

    /** The name of the job file, or null where none is wanted. */
    val jobName: String? = if (options.hasJobFile) fileName(project, "job", "gbrjob") else null

    /** The file of the layer with this [index]. */
    fun file(index: Int): ExportedFile {
        val layer = layers[index]
        val writer = GerberWriter(options.plot.format, origin)
        for (drawn in listOf(layer) + (options.onAllLayers - layer)) drawLayer(LayerDesk(book, drawn, options.plot, writer))
        val attributes = listOfNotNull(
            "TF.FileFunction," + fileFunction(layer, board.layers.copperCount),
            polarity(layer)?.let { "TF.FilePolarity,$it" },
        )
        return ExportedFile(names[index], writer.file(header + attributes, stamp.remark()))
    }

    /** The file that says what the others are, or null where it is not wanted. */
    fun jobFile(): ExportedFile? = jobName?.let { ExportedFile(it, JobFile(book, stamp).text(layers.zip(names))) }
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
