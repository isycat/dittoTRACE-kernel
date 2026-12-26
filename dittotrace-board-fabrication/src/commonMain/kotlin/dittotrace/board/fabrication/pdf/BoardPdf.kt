package dittotrace.board.fabrication.pdf

import dittotrace.board.Board
import dittotrace.board.fabrication.DrillDesk
import dittotrace.board.fabrication.DrillMap
import dittotrace.board.fabrication.DrillOptions
import dittotrace.board.fabrication.ExportStamp
import dittotrace.board.fabrication.ExportedFile
import dittotrace.board.fabrication.LayerDesk
import dittotrace.board.fabrication.PlotOptions
import dittotrace.board.fabrication.drawLayer
import dittotrace.board.fabrication.outline
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PadItem
import dittotrace.board.view.ViaItem
import dittotrace.drawing.Color
import dittotrace.drawing.DrawingSheet
import dittotrace.drawing.FontSource
import dittotrace.drawing.FramePage
import dittotrace.files.usualDrawingSheet
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.RealPoint
import dittotrace.gerber.FlashedShape
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.compareNatural
import dittotrace.model.displayOrder
import dittotrace.pdf.PdfBookmark
import dittotrace.pdf.PdfFacts
import dittotrace.pdf.PdfPage
import dittotrace.pdf.PdfPen
import dittotrace.pdf.PdfPlacement
import dittotrace.pdf.draw
import dittotrace.pdf.pdfFile
import dittotrace.work.mapInParallel

/** A page with [layers] of a board, of which later ones cover those before them. */
data class BoardPage(val name: String, val layers: List<Layer>, val isMirrored: Boolean = false) {
    companion object {
        /** A page for each layer of [board] that is in [wanted], or for all. Those of the back are seen from behind where [mirrorsBack]. */
        fun each(board: Board, wanted: LayerSet = board.layers.enabled, mirrorsBack: Boolean = false): List<BoardPage> =
            (wanted and board.layers.enabled).displayOrder().map { BoardPage(board.layers.name(it), listOf(it), mirrorsBack && it.isBack) }
    }
}

/** What is in the PDF file of a board, and how it looks. */
data class BoardPdfOptions(
    val pages: List<BoardPage>,
    /** Layers that are also on every page, under the others, such as the outline of the board. */
    val onAllPages: List<Layer> = emptyList(),
    /** Whether pages follow with the holes, a sign for each size, and a list of them. */
    val hasDrillMaps: Boolean = false,
    /** Whether a page follows with the size of the board and what it is made of. */
    val hasStack: Boolean = false,
    /** The colours, or null for black on white. */
    val colors: BoardColors? = BoardColors(),
    /** How much larger than the board the drawing is, or null to fill most of the paper. */
    val scale: Double? = 1.0,
    val holes: HoleMarks = HoleMarks.REAL,
    /** What is around each page, or null for nothing. */
    val drawingSheet: DrawingSheet? = usualDrawingSheet(),
    val plot: PlotOptions = PlotOptions(),
) {
    /** How holes show in the pads: not at all, as small marks, or in their size. */
    enum class HoleMarks { NONE, SMALL, REAL }
}

/** The PDF file of the board of [book] with the pages that [options] ask for, or null where they ask for none. */
fun boardPdf(book: RuleBook, options: BoardPdfOptions, stamp: ExportStamp, fonts: FontSource = FontSource.NONE): ExportedFile? =
    BoardBook(book, options, stamp, fonts).file()

private class BoardBook(
    private val book: RuleBook,
    private val options: BoardPdfOptions,
    private val stamp: ExportStamp,
    private val fonts: FontSource,
) {
    private val facts = book.facts
    private val board = facts.board
    private val texts = facts.view.texts
    private val program = "${stamp.application} ${stamp.version}".trim()

    /** All that is drawn on the board. */
    private val extent: Box by lazy {
        var box = Box.EMPTY
        facts.view.forEach { if (it.parent == null) box = box.merged(it.box) }
        box
    }

    private val footprints: List<FootprintItem> = buildList { facts.view.forEach { if (it is FootprintItem) add(it) } }
    private val vias: List<ViaItem> = buildList { facts.view.forEach { if (it is ViaItem && it.parent == null) add(it) } }

    fun file(): ExportedFile? {
        val layerPages = mapInParallel(options.pages.size) { draw(options.pages[it]) }
        val further = drillPages() + stackPage()
        val pages =
            layerPages.zip(options.pages) { page, wanted -> PdfBookmark(wanted.name, page, children = parts(wanted, page)) } + further
        if (pages.isEmpty()) return null
        fun shown(text: String) = texts.shownOnFrame(text, program)
        val title = shown("\${TITLE}").ifEmpty { texts.project.name }
        val facts = PdfFacts(title, stamp.time, program, variable("AUTHOR"), variable("SUBJECT"))
        return ExportedFile(texts.project.name + ".pdf", pdfFile(facts, pages.mapNotNull { it.page }, pages))
    }

    /** What the variable [name] stands for, or nothing where it is none. */
    private fun variable(name: String): String = "\${$name}".let { text -> texts.filled(text).takeIf { it != text }.orEmpty() }

    /** An empty page with its frame. */
    private fun startPage(): PdfPage {
        val paper = board.paper
        val page = PdfPage(RealPoint(paper.widthInMillimetres, paper.heightInMillimetres), PdfPlacement(UNITS_PER_MILLIMETRE))
        options.drawingSheet?.let { sheet ->
            val frame = FramePage(paper, isFirst = true, UNITS_PER_MILLIMETRE, THIN_PEN, fonts)
            PdfPen(page, ERROR, fonts = fonts).draw(sheet, frame, options.colors?.drawingSheet ?: BLACK, options.colors == null) {
                texts.shownOnFrame(it, program)
            }
        }
        return page
    }

    /** Puts [area] in the middle of the paper, or leaves it where it is on the sheet if it has its real size and [canStay]. */
    private fun placementOf(area: Box, isMirrored: Boolean, canStay: Boolean = true): PdfPlacement {
        val paper = board.paper.run { RealPoint(widthInMillimetres, heightInMillimetres) * UNITS_PER_MILLIMETRE }
        val isEmpty = area.width <= 0 || area.height <= 0
        val fitting = if (isEmpty) 1.0 else minOf(paper.x / area.width, paper.y / area.height) * SHARE_OF_PAPER
        val scale = options.scale ?: fitting
        if (canStay && scale == 1.0) return PdfPlacement(UNITS_PER_MILLIMETRE, isMirrored = isMirrored)
        val used = if (canStay) scale else minOf(scale, fitting)
        val center = if (isEmpty) Point.ZERO else area.center
        val across = paper.x / 2 / used
        // On a mirrored page the origin is in the right corner, and x goes to the left from there.
        val origin = RealPoint(center.x - across, center.y - paper.y / 2 / used)
        return PdfPlacement(UNITS_PER_MILLIMETRE, used, Point(origin.x.rounded(), origin.y.rounded()), isMirrored)
    }

    private fun draw(wanted: BoardPage): PdfPage {
        val page = startPage()
        page.placement = placementOf(extent, wanted.isMirrored)
        val target = PdfTarget(PdfPen(page, ERROR, options.plot.dashes, fonts))
        val layers = options.onAllPages.filter { it !in wanted.layers } + wanted.layers
        for (layer in layers) {
            page.take(options.colors?.get(layer) ?: BLACK)
            drawLayer(LayerDesk(book, layer, options.plot.copy(keepsSilkOffOpenings = false), target))
        }
        if (options.holes != BoardPdfOptions.HoleMarks.NONE) drawHoles(page, target, LayerSet.of(layers))
        return page
    }

    /** Leaves the holes white in what is around them, and draws those black that nothing is around. */
    private fun drawHoles(page: PdfPage, target: PdfTarget, layers: LayerSet) {
        val most = if (options.holes == BoardPdfOptions.HoleMarks.SMALL) SMALL_HOLE else Int.MAX_VALUE
        page.take(WHITE)
        for (via in vias) {
            val size = via.item.stack.drill?.size ?: continue
            if (via.layers.any { it in layers }) target.disc(via.item.at, minOf(size.x, most))
        }
        for (pad in footprints.flatMap { it.pads }) {
            val drill = pad.item.stack.drill ?: continue
            if (drill.size.x <= 0) continue
            page.take(if (pad.isAround(drill.size, layers)) WHITE else BLACK)
            if (drill.isSlot) {
                target.flash(FlashedShape.Oval(drill.size, pad.placed.angle), pad.placed.at)
            } else {
                target.disc(pad.placed.at, minOf(drill.size.x, most))
            }
        }
    }

    private fun PadItem.isAround(hole: Point, layers: LayerSet): Boolean = this.layers.any { layer ->
        layer in layers && item.stack.shape(layer).size.let { it.x > hole.x || it.y > hole.y }
    }

    /** The parts on the sides of the board that a page shows. */
    private fun parts(wanted: BoardPage, page: PdfPage): List<PdfBookmark> {
        val isFront = wanted.layers.any { it.isFront }
        val isBack = wanted.layers.any { it.isBack }
        return footprints.filter { it.item.reference.isNotEmpty() && if (it.item.isOnBack) isBack else isFront }
            .sortedWith { a, b -> compareNatural(a.item.reference, b.item.reference) }
            .map { PdfBookmark(it.item.reference, page, it.box) }
    }

    private fun drillPages(): List<PdfBookmark> {
        if (!options.hasDrillMaps) return emptyList()
        val desk = DrillDesk(facts, DrillOptions(), stamp)
        val outline = desk.outline()
        val board = outline.fold(Box.EMPTY) { box, item -> box.merged(item.box) }
        return desk.wanted.filter { it.tools.isNotEmpty() }.map { set ->
            val page = startPage()
            val area = board.merged(DrillMap.listBox(board, set.tools))
            page.placement = placementOf(area, isMirrored = false, canStay = false)
            page.take(BLACK)
            DrillMap(PdfTarget(PdfPen(page, ERROR, fonts = fonts)), outline).draw(set.tools)
            PdfBookmark("Holes " + desk.fileName(set.span, set.plating).removePrefix(desk.name).trim('-', '_'), page)
        }
    }

    private fun stackPage(): List<PdfBookmark> {
        if (!options.hasStack) return emptyList()
        val page = startPage()
        val table = StackTable(facts)
        val paper = board.paper.run { RealPoint(widthInMillimetres, heightInMillimetres) * UNITS_PER_MILLIMETRE }
        val scale = minOf(1.0, paper.x / table.size.x, paper.y / table.size.y)
        page.placement = PdfPlacement(UNITS_PER_MILLIMETRE, scale)
        table.draw(PdfPen(page, ERROR, fonts = fonts), BLACK)
        return listOf(PdfBookmark("Board", page))
    }

    private companion object {
        const val UNITS_PER_MILLIMETRE = 1e6
        const val ERROR = 5_000
        const val THIN_PEN = 150_000
        const val SMALL_HOLE = 350_000

        /** How much of the paper a board takes that is made to fit. */
        const val SHARE_OF_PAPER = 0.8
        val BLACK = Color(0.0, 0.0, 0.0)
        val WHITE = Color(1.0, 1.0, 1.0)
    }
}
