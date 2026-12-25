package dittotrace.drawing

import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.cos
import dittotrace.geometry.sin

/** Turns characters into strokes or outlines. */
interface Font {
    val name: String

    /** Whether text is drawn with a pen, whose width comes from the text, rather than filled. */
    val isStroke: Boolean

    /** The distance between the baselines of lines of text of this [height]. */
    fun interline(height: Double): Double

    /** Lays out [run] with its baseline beginning at [at], gives it to [output], and returns where the next character goes. */
    fun layOut(run: TextRun, at: Point, size: Point, style: RunStyle, output: TextOutput = TextOutput.NONE): Point
}

/** The part of a [text] from [start] up to [end]. */
class TextRun(val text: String, val start: Int = 0, val end: Int = text.length)

/** Where laid out text goes: its glyphs, placed as [placement] says, to [sink], and the space it takes to [bounds]. */
class TextOutput(val placement: Placement = Placement.NONE, val sink: GlyphSink? = null, val bounds: Bounds? = null) {
    companion object {
        val NONE: TextOutput = TextOutput()
    }
}

data class RunStyle(val isItalic: Boolean = false, val isBold: Boolean = false, val script: Script = Script.NONE) {
    enum class Script { NONE, SUBSCRIPT, SUPERSCRIPT }

    companion object {
        val PLAIN: RunStyle = RunStyle()
    }
}

/** Takes the glyphs of a text as they are laid out. */
interface GlyphSink {
    /** A pen stroke. The first [size] numbers of [points] are the x and y of its points in turn; the array is used again. */
    fun stroke(points: DoubleArray, size: Int)

    /** A filled glyph. */
    fun fill(outline: PolygonSet)
}

/** How laid out text is mirrored left to right and then turned, both about [origin]. */
class Placement(val origin: Point, val angle: Angle, val isMirrored: Boolean) {
    private val sine = angle.sin()
    private val cosine = angle.cos()
    private val isTurned = !angle.isZero

    /** Places the first [size] numbers of [points], x and y in turn. */
    fun place(points: DoubleArray, size: Int) {
        if (!isTurned && !isMirrored) return
        for (i in 0 until size step 2) {
            val x = if (isMirrored) origin.x - points[i] else points[i] - origin.x
            val y = points[i + 1] - origin.y
            points[i] = (if (isTurned) y * sine + x * cosine else x) + origin.x
            points[i + 1] = (if (isTurned) y * cosine - x * sine else y) + origin.y
        }
    }

    companion object {
        val NONE: Placement = Placement(Point.ZERO, Angle.ZERO, isMirrored = false)
    }
}

/** A box that grows. */
class Bounds {
    var box: Box = Box.EMPTY
        private set

    fun add(a: Point, b: Point) {
        box = box.merged(Box.ofCorners(a, b))
    }
}

/** The fonts of the program that uses the kernel. */
fun interface FontSource {
    /** The font called [name], or the one that stands in for it, or null for KiCad's stroke font. */
    fun find(name: String, isBold: Boolean, isItalic: Boolean): Font?

    companion object {
        val NONE: FontSource = FontSource { _, _, _ -> null }
    }
}

internal const val INTERLINE = 1.68
internal const val ITALIC_TILT = 1.0 / 8
