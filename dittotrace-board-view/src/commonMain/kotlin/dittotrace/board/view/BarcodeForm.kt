package dittotrace.board.view

import dittotrace.barcode.Code
import dittotrace.barcode.Modules
import dittotrace.barcode.code128
import dittotrace.barcode.code39
import dittotrace.barcode.dataMatrixCode
import dittotrace.barcode.microQrCode
import dittotrace.barcode.qrCode
import dittotrace.board.Barcode
import dittotrace.drawing.FontSource
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.TextFormat
import dittotrace.drawing.VerticalAlign
import dittotrace.drawing.normalPenWidth
import dittotrace.geometry.Box
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Shape
import dittotrace.geometry.fracture
import dittotrace.geometry.inflate
import dittotrace.geometry.mirrored
import dittotrace.geometry.scaled
import dittotrace.geometry.subtract

/** A code for machines that says [text], and that text under it where it is shown. */
class BarcodeForm(val source: Barcode, val text: String, private val fonts: FontSource, private val isMirrored: Boolean) : Form {
    /** The modules, or why there are none. */
    val code: Code = when (source.kind) {
        Barcode.Kind.CODE_39 -> code39(text)
        Barcode.Kind.CODE_128 -> code128(text)
        Barcode.Kind.DATA_MATRIX -> dataMatrixCode(text)
        Barcode.Kind.QR -> qrCode(text, source.redundancy)
        Barcode.Kind.MICRO_QR -> microQrCode(text, source.redundancy)
    }

    /** All that is drawn. */
    val area: PolygonSet = area()

    override val box: Box = area.box

    override val shape: Shape get() = area

    override fun addTo(target: PolygonSet, clearance: Int, error: Int, side: ErrorSide) {
        if (clearance == 0) return target.add(area)
        target.add(area.copy().also { it.inflate(clearance, CornerStyle.CHAMFERED_ACUTE, error) })
    }

    /** The boxes about the symbol and about its text, each grown by [clearance]. */
    fun hull(clearance: Int): PolygonSet {
        val symbol = (code as? Modules)?.let(::symbol) ?: return PolygonSet()
        val parts = listOfNotNull(symbol, if (source.showsText && symbol.isNotEmpty()) caption(symbol.box) else null)
        return PolygonSet(
            parts.flatMapTo(mutableListOf()) {
                PolygonSet(it.box.inflated(clearance)).rotated(source.angle, source.at).polygons
            },
        )
    }

    private fun area(): PolygonSet {
        val symbol = (code as? Modules)?.let(::symbol) ?: PolygonSet()
        val whole = symbol.copy()
        if (source.showsText && symbol.isNotEmpty()) whole.add(caption(symbol.box))
        whole.fracture()
        val upright = if (source.isKnockout && whole.isNotEmpty()) knockedOut(whole) else whole
        val seen = if (isMirrored) upright.mirrored(source.at, Flip.LEFT_RIGHT) else upright
        return if (source.angle.isZero) seen else seen.rotated(source.angle, source.at)
    }

    private fun symbol(modules: Modules): PolygonSet {
        val drawn = PolygonSet()
        val height = if (modules.height == 1) BAR_HEIGHT else 1
        modules.forEachRun { x, y, length ->
            val from = Point(2 * x - modules.width, (2 * y - modules.height) * height)
            drawn.add(PolygonSet(Box.ofCorners(from, from + Point(2 * length, 2 * height))))
        }
        if (drawn.isEmpty()) return drawn
        val box = drawn.box
        val corner = source.at - Point(source.size.x / 2, source.size.y / 2)
        val otherCorner = source.at + Point(source.size.x / 2, source.size.y / 2)
        val size = Point(maxOf(otherCorner.x - corner.x, LEAST_SIZE), maxOf(otherCorner.y - corner.y, LEAST_SIZE))
        val scaled = drawn.scaled(size.x.toDouble() / box.width, size.y.toDouble() / box.height, box.center)
        return scaled.moved((corner + otherCorner) / 2 - scaled.box.center)
    }

    /** The text, its middle under that of [symbol]. */
    private fun caption(symbol: Box): PolygonSet {
        val height = maxOf(1, source.textHeight)
        val format = TextFormat(
            size = Point(height, height),
            thickness = maxOf(1, normalPenWidth(height)),
            horizontal = HorizontalAlign.CENTER,
            vertical = VerticalAlign.CENTER,
        )
        val glyphs = TextForm(text, Point.ZERO, format, fonts).glyphArea(FINE_ERROR, ErrorSide.INSIDE)
        if (glyphs.isEmpty()) return glyphs
        val box = glyphs.box
        return glyphs.moved(Point(symbol.center.x - box.center.x, symbol.bottom - box.top + CAPTION_GAP))
    }

    private fun knockedOut(code: PolygonSet): PolygonSet {
        val tenth = (minOf(source.size.x, source.size.y) + 9) / 10
        val margin = (tenth + MARGIN_STEP - 1) / MARGIN_STEP * MARGIN_STEP
        val field = PolygonSet(code.box.inflated(maxOf(source.margin.x, margin), maxOf(source.margin.y, margin)))
        field.subtract(code)
        field.fracture()
        return field
    }

    private companion object {
        /** The height of bars in modules, before they are drawn as high as the code is to be. */
        const val BAR_HEIGHT = 50
        const val LEAST_SIZE = 10_000
        const val CAPTION_GAP = 1_000_000
        const val MARGIN_STEP = 100_000
    }
}
