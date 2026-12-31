package dittotrace.schematic.pdf

import dittotrace.drawing.Color
import dittotrace.drawing.DashLengths
import dittotrace.drawing.DrawingSheet
import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.FontSource
import dittotrace.drawing.FramePage
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.drawing.hatching
import dittotrace.drawing.textBox
import dittotrace.geometry.Point
import dittotrace.model.UuidPath
import dittotrace.model.compareNatural
import dittotrace.pdf.PdfBookmark
import dittotrace.pdf.PdfPage
import dittotrace.pdf.PdfPen
import dittotrace.pdf.PdfTarget
import dittotrace.pdf.draw
import dittotrace.pdf.drawPicture
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Label
import dittotrace.schematic.Note
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.Symbol
import dittotrace.schematic.TextBox
import dittotrace.schematic.view.Drawn
import dittotrace.schematic.view.Layer
import dittotrace.schematic.view.SheetView
import dittotrace.schematic.view.drawn

/** The pages that something on a sheet can lead to: the one with a number, and the one that the sheet is on. */
internal class LinkedPages(val numbered: (String) -> PdfPage?, val parent: PdfPage?)

/** Draws one sheet on its page. */
internal class SheetPdf(
    private val view: SheetView,
    private val page: PdfPage,
    private val options: SchematicPdfOptions,
    private val fonts: FontSource,
    private val pageAt: (UuidPath) -> PdfPage?,
) {
    private val colors = options.colors
    private val style = view.schematic.settings.style
    private val pen = PdfPen(page, ERROR, DashLengths(style.dash, style.gap), fonts)

    /** What shines through things that are drawn paler. */
    private val behind = if (colors != null && options.hasPaperColor) colors.paper else WHITE

    fun drawPaper(frame: FramePage, sheet: DrawingSheet?, shown: (String) -> String) {
        if (colors != null && options.hasPaperColor) {
            val corner = frame.paper.run { Point(widthInUnits(UNITS_PER_MIL), heightInUnits(UNITS_PER_MIL)) }
            pen.draw(Graphic(Figure.Rectangle(Point.ZERO, corner), Stroke(width = -1)), colors.paper, colors.paper)
        }
        if (sheet != null) pen.draw(sheet, frame, colors?.drawingSheet ?: BLACK, isPlain = colors == null, shown)
    }

    fun drawItems() {
        val parts = ArrayList<Drawn>()
        // What is left out of simulations is marked on the screen only.
        view.file.items.forEach { handle, _ -> parts += view.drawn(handle).filter { it.layer != Layer.NOT_SIMULATED } }
        parts.sortBy { it.layer }
        parts.forEach(::draw)
    }

    private fun draw(part: Drawn) = when (part) {
        is Drawn.Shape -> draw(part)
        is Drawn.Text -> {
            pen.draw(part.text, part.at, part.format, colorOf(part, part.format.color))
            linkOf(part.text)?.let { page.link(textBox(part.text, part.at, part.format, fonts), it) }
        }
        is Drawn.Picture -> pen.drawPicture(part.picture.content, part.picture.at, part.size, colorOf(part, Color.UNSPECIFIED))
    }

    private fun draw(part: Drawn.Shape) {
        val graphic = part.graphic
        val line = colorOf(part, graphic.stroke.color)
        val kind = graphic.fill.kind
        when {
            kind.isHatched -> graphic.hatching(style.lineWidth / 2, style.lineWidth * HATCH_STEP, ERROR)?.let {
                pen.fill(it.area, colorOf(part, graphic.fill.color, part.layer.front))
            }
            kind == Fill.Kind.NONE || kind == Fill.Kind.OUTLINE -> pen.draw(graphic, line, line.takeIf { kind == Fill.Kind.OUTLINE })
            // A background would only hide what is under it where there are no colours.
            else -> if (colors != null) {
                val own = if (kind == Fill.Kind.COLOR) graphic.fill.color else Color.UNSPECIFIED
                val inside = colorOf(part, own, if (kind == Fill.Kind.BACKGROUND) Layer.SYMBOL_BACKGROUND else part.layer)
                pen.draw(graphic, line, inside.takeIf { it.alpha > 0 })
            }
        }
    }

    /** The colour of what has [own], or none, and is on [layer]. */
    private fun colorOf(part: Drawn, own: Color, layer: Layer = part.layer): Color {
        val full = if (colors == null) {
            BLACK
        } else if (own.isUnspecified) {
            colors[layer]
        } else {
            own
        }
        return if (part.isDimmed && layer != Layer.NOT_FITTED) full.dimmed() else full
    }

    /** This without its hue and half as strong. */
    private fun Color.dimmed(): Color {
        val gray = (maxOf(red, green, blue) + minOf(red, green, blue)) / 2
        return Color((gray + behind.red) / 2, (gray + behind.green) / 2, (gray + behind.blue) / 2, alpha)
    }

    /** The layer with the lines of what this is the inside of. */
    private val Layer.front: Layer
        get() = when (this) {
            Layer.NOTE_BACKGROUND -> Layer.NOTE
            Layer.SYMBOL_BACKGROUND -> Layer.SYMBOL
            else -> this
        }

    fun link(pages: LinkedPages) = view.file.items.forEach { handle, item ->
        targetOf(item, pages)?.let { page.link(view.box(handle), it) }
    }

    private fun targetOf(item: SchematicItem, pages: LinkedPages): PdfTarget? = when (item) {
        is Sheet -> pageAt(view.path + item.id)?.let(PdfTarget::Page)
        is Label -> if (item.kind == Label.Kind.HIERARCHICAL) pages.parent?.let(PdfTarget::Page) else targetOf(item.content.link, pages)
        is Note -> targetOf(item.content.link, pages)
        is TextBox -> targetOf(item.box.content.link, pages)
        else -> null
    }

    /** Where the [link] of a text leads: `#` and the number of a page, or an address. */
    private fun targetOf(link: String, pages: LinkedPages): PdfTarget? = when {
        link.isEmpty() -> null
        link.startsWith('#') -> pages.numbered(link.drop(1))?.let(PdfTarget::Page)
        else -> PdfTarget.Web(link)
    }

    private fun linkOf(text: String): PdfTarget? =
        text.takeIf { (it.startsWith("https://") || it.startsWith("http://")) && it.none(Char::isWhitespace) }?.let(PdfTarget::Web)

    /** The symbols of the sheet, but for those that stand for power. */
    fun bookmarks(): List<PdfBookmark> {
        val symbols = ArrayList<PdfBookmark>()
        view.file.items.forEach { handle, item ->
            if (item !is Symbol) return@forEach
            val reference = view.texts.symbols.reference(PlacedSymbol(view.place, item))
            if (reference.startsWith('#')) return@forEach
            val value = item.fields.find { it.kind == FieldKind.VALUE }?.text.orEmpty()
            symbols += PdfBookmark(if (value.isEmpty()) reference else "$reference ($value)", page, view.box(handle))
        }
        symbols.sortWith { a, b -> compareNatural(a.title, b.title) }
        return symbols
    }

    private companion object {
        const val ERROR = 100
        const val UNITS_PER_MIL = 254
        const val HATCH_STEP = 20
        val BLACK = Color(0.0, 0.0, 0.0)
        val WHITE = Color(1.0, 1.0, 1.0)
    }
}
