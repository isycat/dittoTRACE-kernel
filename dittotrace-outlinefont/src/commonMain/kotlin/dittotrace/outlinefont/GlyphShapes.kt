package dittotrace.outlinefont

import dittotrace.geometry.RealPoint

/** Takes the outline of a glyph, in units of the font and with y going up. Each contour is closed where the next begins. */
internal interface GlyphPen {
    fun moveTo(x: Double, y: Double)

    fun lineTo(x: Double, y: Double)

    fun curveTo(control: RealPoint, end: RealPoint)

    fun curveTo(first: RealPoint, second: RealPoint, end: RealPoint)
}

internal fun interface GlyphShapes {
    /** Draws a glyph with [pen]; false if the font has no outline for it. */
    fun draw(glyph: Int, pen: GlyphPen): Boolean
}

/** Outlines of quadratic curves, as TrueType has them. */
internal class TrueTypeShapes(
    private val locations: FontTable,
    private val shapes: FontTable,
    private val hasLongLocations: Boolean,
    private val glyphCount: Int,
    private val leftBearing: (Int) -> Int,
) : GlyphShapes {
    private class Outline {
        val x = ArrayList<Double>()
        val y = ArrayList<Double>()
        val isOnCurve = ArrayList<Boolean>()
        val ends = ArrayList<Int>()

        fun add(piece: Outline, byX: Double, byY: Double) {
            val offset = x.size
            piece.x.mapTo(x) { it + byX }
            piece.y.mapTo(y) { it + byY }
            isOnCurve += piece.isOnCurve
            piece.ends.mapTo(ends) { it + offset }
        }
    }

    override fun draw(glyph: Int, pen: GlyphPen): Boolean {
        if (glyph !in 0 until glyphCount) return false
        val outline = outline(glyph, 0) ?: return false
        val shift = if (outline.ends.isEmpty()) 0 else leftBearing(glyph) - shape(glyph).i16(LEFT_AT)
        for (i in outline.x.indices) outline.x[i] += shift.toDouble()
        var start = 0
        for (end in outline.ends) {
            if (end >= start) drawContour(outline, start, end, pen)
            start = end + 1
        }
        return true
    }

    private fun shape(glyph: Int): FontTable {
        fun location(i: Int) = if (hasLongLocations) locations.u32(Int.SIZE_BYTES * i) else 2 * locations.u16(2 * i)
        val start = location(glyph)
        return shapes.part(start, location(glyph + 1) - start)
    }

    private fun outline(glyph: Int, depth: Int): Outline? {
        val table = shape(glyph)
        val contours = table.i16(0)
        return when {
            table.size == 0 || contours == 0 -> Outline()
            contours > 0 -> simple(table, contours)
            depth < DEEPEST -> composite(table, depth)
            else -> null
        }
    }

    private fun simple(table: FontTable, contours: Int): Outline? {
        val outline = Outline()
        for (i in 0 until contours) outline.ends += table.u16(HEADER + 2 * i)
        if (outline.ends.zipWithNext().any { (a, b) -> b < a }) return null
        val count = outline.ends.last() + 1
        var at = HEADER + 2 * contours
        at += 2 + table.u16(at)
        if (count > table.size * MOST_REPEATS) return null
        val marks = IntArray(count)
        var i = 0
        while (i < count) {
            val mark = table.u8(at++)
            val times = if (mark and REPEATS != 0) table.u8(at++) + 1 else 1
            repeat(minOf(times, count - i)) { marks[i++] = mark }
        }
        fun read(to: MutableList<Double>, isShort: Int, isSame: Int) {
            var value = 0
            for (mark in marks) {
                if (mark and isShort != 0) {
                    val change = table.u8(at++)
                    value += if (mark and isSame != 0) change else -change
                } else if (mark and isSame == 0) {
                    value += table.i16(at)
                    at += 2
                }
                to += value.toDouble()
            }
        }
        read(outline.x, isShort = 0x02, isSame = 0x10)
        read(outline.y, isShort = 0x04, isSame = 0x20)
        marks.mapTo(outline.isOnCurve) { it and 1 != 0 }
        return outline
    }

    private fun composite(table: FontTable, depth: Int): Outline? {
        val whole = Outline()
        var at = HEADER
        var pieces = 0
        do {
            val marks = table.u16(at)
            val piece = outline(table.u16(at + 2), depth + 1)
            if (piece == null || ++pieces > MOST_PIECES) return null
            val hasWords = marks and HAS_WORDS != 0
            val hasOffset = marks and HAS_OFFSET != 0
            val arguments = at + 4
            fun argument(i: Int) = when {
                hasWords -> if (hasOffset) table.i16(arguments + 2 * i) else table.u16(arguments + 2 * i)
                else -> if (hasOffset) table.i8(arguments + i) else table.u8(arguments + i)
            }
            val factors = arguments + if (hasWords) 2 * 2 else 2
            at = factors + piece.stretch(table, factors, marks)
            val first = argument(0)
            val second = argument(1)
            if (hasOffset) {
                whole.add(piece, first.toDouble(), second.toDouble())
            } else {
                if (first !in whole.x.indices || second !in piece.x.indices) return null
                whole.add(piece, whole.x[first] - piece.x[second], whole.y[first] - piece.y[second])
            }
        } while (marks and HAS_MORE != 0)
        return whole
    }

    /** Stretches and turns a piece by the factors that its [marks] say stand at [at], and returns how many bytes they take. */
    private fun Outline.stretch(table: FontTable, at: Int, marks: Int): Int {
        fun factor(i: Int) = table.i16(at + 2 * i) / FIXED_ONE
        val count = when {
            marks and HAS_SCALE != 0 -> 1
            marks and HAS_SCALES != 0 -> 2
            marks and HAS_MATRIX != 0 -> MATRIX_SIZE
            else -> return 0
        }
        val isTurned = count == MATRIX_SIZE
        val xx = factor(0)
        val yy = factor(count - 1)
        val yx = if (isTurned) factor(1) else 0.0
        val xy = if (isTurned) factor(2) else 0.0
        for (i in x.indices) {
            val before = x[i]
            x[i] = before * xx + y[i] * xy
            y[i] = before * yx + y[i] * yy
        }
        return 2 * count
    }

    /** Between two points off the curve lies one on it. */
    private fun drawContour(outline: Outline, from: Int, to: Int, pen: GlyphPen) {
        val (x, y, isOnCurve) = Triple(outline.x, outline.y, outline.isOnCurve)
        fun at(i: Int) = RealPoint(x[i], y[i])
        val first = (from..to).firstOrNull { isOnCurve[it] }
        val startX = if (first != null) x[first] else (x[from] + x[to]) / 2
        val startY = if (first != null) y[first] else (y[from] + y[to]) / 2
        pen.moveTo(startX, startY)
        val count = to - from + 1
        val begin = if (first != null) first + 1 else from
        var control = -1
        for (step in 0 until if (first != null) count - 1 else count) {
            val i = from + (begin - from + step) % count
            if (isOnCurve[i]) {
                if (control < 0) pen.lineTo(x[i], y[i]) else pen.curveTo(at(control), at(i))
                control = -1
            } else {
                if (control >= 0) pen.curveTo(at(control), (at(control) + at(i)) / 2.0)
                control = i
            }
        }
        if (control < 0) pen.lineTo(startX, startY) else pen.curveTo(at(control), RealPoint(startX, startY))
    }

    private companion object {
        const val LEFT_AT = 2
        const val HEADER = 10
        const val REPEATS = 0x08
        const val MOST_REPEATS = 256
        const val DEEPEST = 8
        const val MOST_PIECES = 256
        const val FIXED_ONE = 16384.0

        // What the marks of a piece of an outline say.
        const val HAS_WORDS = 0x01
        const val HAS_OFFSET = 0x02
        const val HAS_SCALE = 0x08
        const val HAS_MORE = 0x20
        const val HAS_SCALES = 0x40
        const val HAS_MATRIX = 0x80
        const val MATRIX_SIZE = 4
    }
}
