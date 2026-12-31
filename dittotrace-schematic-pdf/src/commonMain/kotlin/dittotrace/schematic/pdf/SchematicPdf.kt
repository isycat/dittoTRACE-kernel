package dittotrace.schematic.pdf

import dittotrace.drawing.DrawingSheet
import dittotrace.drawing.FontSource
import dittotrace.drawing.FramePage
import dittotrace.drawing.Paper
import dittotrace.expressions.Surroundings
import dittotrace.files.usualDrawingSheet
import dittotrace.geometry.RealPoint
import dittotrace.outlinefont.fonts
import dittotrace.pdf.PdfBookmark
import dittotrace.pdf.PdfFacts
import dittotrace.pdf.PdfPage
import dittotrace.pdf.PdfPlacement
import dittotrace.pdf.pdfFile
import dittotrace.schematic.NetFacts
import dittotrace.schematic.Schematic
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.view.SheetView

data class SchematicPdfOptions(
    /** The colours, or null for black on white. */
    val colors: SchematicColors? = SchematicColors(),
    /** Whether the page has the colour of the paper on the screen, and not that of the paper it is printed on. */
    val hasPaperColor: Boolean = false,
    /** The paper that sheets are made to fit, or null where each has its own. */
    val paper: Paper.Size? = null,
    /** What is around each sheet, or null for nothing. */
    val drawingSheet: DrawingSheet? = usualDrawingSheet(),
    /** Whether a sheet with the page number is to be in the file. */
    val isWanted: (page: String) -> Boolean = { true },
)

/** A [variant] of a schematic, with what its texts can ask for. Without other [fonts] it has those that it carries. */
class SchematicSource(
    val schematic: Schematic,
    val surroundings: Surroundings,
    val variant: String = "",
    val nets: NetFacts? = null,
    val fonts: FontSource = schematic.embedded.fonts(),
)

/**
 * The PDF file with a page for each sheet of [source], in the order of their page numbers. [creator] names the program and its
 * version, and [time] is as `2026-01-31T12:00:00+01:00`. Null where no sheet is wanted.
 */
fun schematicPdf(source: SchematicSource, options: SchematicPdfOptions, creator: String, time: String): ByteArray? =
    SchematicBook(source, options, creator).file(time)

private class SchematicBook(private val source: SchematicSource, private val options: SchematicPdfOptions, private val creator: String) {
    private val schematic = source.schematic
    private val pages = LinkedHashMap<SheetPlace, PdfPage>()
    private val bookmarks = HashMap<SheetPlace, List<PdfBookmark>>()

    fun file(time: String): ByteArray? {
        val places = schematic.hierarchy.places.filter { schematic.fileAt(it) != null && options.isWanted(it.page) }
        val first = places.firstOrNull() ?: return null
        for (place in places) pages[place] = pageFor(place)
        for ((place, page) in pages) draw(place, page)
        val texts = viewOf(first).texts
        fun shown(text: String) = texts.onFrame(text, first, creator)

        // Where nothing says what a variable is, the text still has it.
        fun variable(name: String) = shown("\${$name}").takeIf { it != "\${$name}" }.orEmpty()
        val facts = PdfFacts(shown("\${TITLE}"), time, creator, variable("AUTHOR"), variable("SUBJECT"))
        return pdfFile(facts, pages.values.toList(), schematic.hierarchy.downward.filter { it.parent == null }.flatMap(::bookmarksOf))
    }

    private fun viewOf(place: SheetPlace) =
        SheetView(place.path, source.surroundings, source.variant, source.nets, source.fonts).also { it.update(schematic) }

    private fun pageFor(place: SheetPlace): PdfPage {
        val own = checkNotNull(schematic.fileAt(place)).paper
        val paper = options.paper?.let { Paper(it, own.isPortrait) } ?: own
        val scale = minOf(paper.width / own.width, paper.height / own.height)
        return PdfPage(RealPoint(paper.widthInMillimetres, paper.heightInMillimetres), PdfPlacement(UNITS_PER_MILLIMETRE, scale))
    }

    private fun draw(place: SheetPlace, page: PdfPage) {
        val view = viewOf(place)
        val drawing = SheetPdf(view, page, options, source.fonts) { path -> pages.entries.find { it.key.path == path }?.value }
        val linked = LinkedPages({ number -> pages.entries.find { it.key.page == number }?.value }, pages[place.parent])
        val sheet = options.drawingSheet
        val frame = FramePage(view.file.paper, place.number == 1, UNITS_PER_MILLIMETRE, schematic.settings.style.lineWidth, source.fonts)
        drawing.drawPaper(frame, sheet) { view.texts.onFrame(it, place, creator) }
        drawing.drawItems()
        drawing.link(linked)
        bookmarks[place] = drawing.bookmarks()
    }

    /** The sheet at [place] with its parts and the sheets on it, or only those where it is not in the file. */
    private fun bookmarksOf(place: SheetPlace): List<PdfBookmark> {
        val below = schematic.hierarchy.downward.filter { it.parent === place }.sortedBy { it.number }.flatMap(::bookmarksOf)
        val page = pages[place] ?: return below
        val name = place.name.ifEmpty { place.file.orEmpty().substringAfterLast('/').substringBeforeLast('.') }
        val title = if (place.page.isEmpty()) name else "${place.page}: $name"
        return listOf(PdfBookmark(title, page, children = below + bookmarks.getValue(place)))
    }

    private companion object {
        const val UNITS_PER_MILLIMETRE = 10_000.0
    }
}
