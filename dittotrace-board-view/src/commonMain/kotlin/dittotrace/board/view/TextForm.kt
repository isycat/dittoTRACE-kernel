package dittotrace.board.view

import dittotrace.board.DrawnText
import dittotrace.drawing.FontSource
import dittotrace.drawing.GlyphSink
import dittotrace.drawing.TextFormat
import dittotrace.drawing.layOutText
import dittotrace.drawing.textBox
import dittotrace.drawing.textShape
import dittotrace.geometry.Box
import dittotrace.geometry.CompoundShape
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.Shape
import dittotrace.geometry.SimplePolygon
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.inflate
import dittotrace.geometry.normalized
import dittotrace.geometry.rotated
import dittotrace.geometry.simplifyInParts
import dittotrace.geometry.subtract
import dittotrace.geometry.unfracture
import dittotrace.maths.rounded

/** What an item without copper covers. */
interface Form {
    val box: Box

    val shape: Shape

    /** The fonts that texts in this ask for and that are not here, so that they look otherwise than they should. */
    val missingFonts: Set<String> get() = emptySet()

    /** Adds what is covered to [target], grown by [clearance] and off by [error] at most on the side [side]. */
    fun addTo(target: PolygonSet, clearance: Int, error: Int, side: ErrorSide)
}

/** Glyphs of [text] at [at], drawn with a font or as they were [drawn] with one that may not be here. */
class TextForm(
    val text: String,
    val at: Point,
    val format: TextFormat,
    private val fonts: FontSource,
    drawn: DrawnText? = null,
    val isKnockout: Boolean = false,
) : Form {
    private val outlines: List<Polyline>? = drawn?.takeIf {
        !format.hasStrokeFace && it.text == text && it.angle.normalized() == format.angle.normalized()
    }?.polygons

    override val missingFonts: Set<String> get() {
        val face = format.face ?: return emptySet()
        val isThere = outlines != null || format.hasStrokeFace || text.isBlank() || fonts.find(face, format.isBold, format.isItalic) != null
        return if (isThere) emptySet() else setOf(face)
    }

    /** The strokes and outlines of the glyphs. */
    val glyphs: CompoundShape by lazy(LazyThreadSafetyMode.PUBLICATION) {
        outlines?.let { CompoundShape(it.map(::SimplePolygon)) } ?: textShape(text, at, format, fonts)
    }

    /** The lines that a pen draws the text with. A pen that is not as wide as the text asks for also begins elsewhere. */
    fun penLines(): List<Segment> {
        val pen = format.penWidth()
        val drawn = if (pen == format.thickness) glyphs else textShape(text, at, format.copy(thickness = pen, isBold = false), fonts)
        return drawn.parts.map { (it as ThickSegment).segment }
    }

    /** The outlines of each glyph, or null where the text is drawn with a pen. */
    fun glyphOutlines(): List<PolygonSet>? {
        if (outlines != null) return outlines.map { line -> PolygonSet(line).also { it.unfracture() } }
        val font = format.font(fonts)
        if (font.isStroke) return null
        val glyphs = ArrayList<PolygonSet>()
        val sink = object : GlyphSink {
            override fun stroke(points: DoubleArray, size: Int) = Unit

            override fun fill(outline: PolygonSet) {
                glyphs += outline.copy()
            }
        }
        font.layOutText(text, at, format, sink)
        return glyphs
    }

    /** The box of the lines of the text before they are turned. */
    val lineBox: Box by lazy(LazyThreadSafetyMode.PUBLICATION) { textBox(text, at, format, fonts) }

    /** How far the field that a text is cut out of goes beyond it. */
    private val margin = if (isKnockout) maxOf((format.penWidth() / 2.0).rounded(), (format.size.y / KNOCKOUT_SHARE).rounded()) else 0

    /** [lineBox] and what the text is cut out of. */
    val lineArea: Box get() = lineBox.inflated(margin)

    override val box: Box by lazy(LazyThreadSafetyMode.PUBLICATION) {
        lineArea.let { if (format.angle.isZero) it else it.rotated(at, format.angle) }
    }

    override val shape: Shape by lazy(LazyThreadSafetyMode.PUBLICATION) {
        if (isKnockout) PolygonSet().also { addTo(it, 0, FINE_ERROR, ErrorSide.INSIDE) } else glyphs
    }

    override fun addTo(target: PolygonSet, clearance: Int, error: Int, side: ErrorSide) {
        val glyphs = glyphArea(error, side)
        if (isKnockout) {
            target.add(hull(glyphs, margin + clearance).also { it.subtract(glyphs) })
            return
        }
        val growth = if (side.isOutside) clearance + error else clearance
        if (growth > 0) glyphs.inflate(growth, CornerStyle.ROUNDED, error)
        target.add(glyphs)
    }

    /** The rectangle along the text that all of it is in, [clearance] from it on each side. */
    fun hull(clearance: Int, error: Int, side: ErrorSide): PolygonSet = hull(PolygonSet().also { addTo(it, 0, error, side) }, clearance)

    /** The union of the glyphs. */
    fun glyphArea(error: Int, side: ErrorSide): PolygonSet = glyphs.toPolygons(error, side).also { it.simplifyInParts() }

    private fun hull(glyphs: PolygonSet, clearance: Int): PolygonSet {
        if (glyphs.isEmpty()) return PolygonSet()
        val upright = if (format.angle.isZero) glyphs else glyphs.rotated(-format.angle, at)
        val hull = PolygonSet(upright.box.inflated(clearance))
        return if (format.angle.isZero) hull else hull.rotated(format.angle, at)
    }

    /** The block that the lines of the text are in, turned as they are. */
    fun block(): Shape = PolygonSet(lineArea).let { if (format.angle.isZero) it else it.rotated(format.angle, at) }

    /** Whether [p] is on the lines of the text or within [accuracy] of them. */
    fun covers(p: Point, accuracy: Int = 0): Boolean = p.rotated(at, -format.angle) in lineArea.inflated(accuracy)

    private companion object {
        const val KNOCKOUT_SHARE = 9.0
    }
}

internal const val FINE_ERROR = 5_000
