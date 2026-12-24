package dittotrace.drawing

import dittotrace.geometry.Point
import dittotrace.maths.rounded
import dittotrace.model.codePointAt
import dittotrace.strokefont.StrokeGlyphs

/** KiCad's own font. */
object StrokeFont : Font {
    override val name: String get() = "KiCad Font"
    override val isStroke: Boolean get() = true

    override fun interline(height: Double): Double = height * INTERLINE * INTERLINE_FIT

    override fun layOut(
        text: String,
        start: Int,
        end: Int,
        at: Point,
        size: Point,
        style: RunStyle,
        placement: Placement,
        sink: GlyphSink?,
        bounds: Bounds?,
    ): Point {
        var width = size.x.toDouble()
        var height = size.y.toDouble()
        var x = at.x
        var y = at.y
        if (style.script != RunStyle.Script.NONE) {
            width *= SCRIPT_SIZE
            height *= SCRIPT_SIZE
            y = (y + height * if (style.script == RunStyle.Script.SUBSCRIPT) SUBSCRIPT_DROP else SUPERSCRIPT_DROP).toInt()
        }
        val pen = sink?.let { Pen(it, width, height, if (style.isItalic) ITALIC_TILT else 0.0, placement) }
        var column = 0
        var i = start
        while (i < end) {
            val code = text.codePointAt(i)
            i += if (code > LAST_SHORT_CODE) 2 else 1
            when (code) {
                TAB -> {
                    column = (column / TAB_WIDTH + 1) * TAB_WIDTH - 1
                    var next = (at.x + size.x.toDouble() * column + size.x * SPACE_WIDTH).toInt()
                    while (size.x > 0 && next <= x) {
                        column += TAB_WIDTH
                        next += size.x * TAB_WIDTH
                    }
                    x = next
                }
                SPACE -> x += (width * SPACE_WIDTH).rounded()
                else -> {
                    val index = (code - SPACE).takeIf { it in 0 until StrokeGlyphs.count } ?: ('?'.code - SPACE)
                    pen?.draw(index, x, y)
                    x += (glyphWidth(index) * width).rounded()
                }
            }
            column++
        }
        bounds?.add(at, Point(x - (width * GAP).rounded(), (y - height).toInt()))
        return Point(x, at.y)
    }

    private fun glyphWidth(index: Int): Double {
        val page = StrokeGlyphs.page(index)
        val start = page.start(index)
        return (page.data[start + 1] - ZERO_LETTER) * UNIT - (page.data[start] - ZERO_LETTER) * UNIT
    }

    private class Pen(
        private val sink: GlyphSink,
        private val width: Double,
        private val height: Double,
        private val tilt: Double,
        private val placement: Placement,
    ) {
        private var points = DoubleArray(STROKE_ROOM)

        fun draw(index: Int, atX: Int, atY: Int) {
            val page = StrokeGlyphs.page(index)
            val data = page.data
            val start = page.start(index)
            val left = (data[start] - ZERO_LETTER) * UNIT
            var size = 0
            for (i in start + 2 until page.end(index) step 2) {
                if (data[i] == PEN_UP) {
                    finish(size)
                    size = 0
                    continue
                }
                if (size == points.size) points = points.copyOf(size * 2)
                val y = (data[i + 1] - ZERO_LETTER - BASELINE) * UNIT * height
                points[size++] = ((data[i] - ZERO_LETTER) * UNIT - left) * width - y * tilt + atX
                points[size++] = y + atY
            }
            finish(size)
        }

        private fun finish(size: Int) {
            if (size == 0) return
            placement.place(points, size)
            sink.stroke(points, size)
        }
    }

    /** Brings the distance of lines to that of older versions. */
    private const val INTERLINE_FIT = 0.9583
    private const val SCRIPT_SIZE = 0.8
    private const val SUBSCRIPT_DROP = 0.15
    private const val SUPERSCRIPT_DROP = -0.35
    private const val GAP = 0.2
    private const val TAB = '\t'.code
    private const val TAB_WIDTH = 4
    private const val SPACE = ' '.code
    private const val LAST_SHORT_CODE = 0xFFFF
    private const val UNIT = 1.0 / 21.0
    private const val BASELINE = 8
    private const val ZERO_LETTER = 'R'.code
    private const val PEN_UP = ' '.code.toByte()
    private const val STROKE_ROOM = 32
    private val SPACE_WIDTH = glyphWidth(0)
}
