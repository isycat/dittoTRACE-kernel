package dittotrace.drawing.files

import dittotrace.drawing.Graphic
import dittotrace.geometry.Bezier
import dittotrace.geometry.RealPoint
import dittotrace.syntax.parseDouble
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.sqrt

/** Reads numbers one after the other, with spaces, commas or nothing between them. */
internal class NumberReader(private val text: String) {
    private var at = 0

    private fun skipSpace() {
        while (at < text.length && (text[at].isWhitespace() || text[at] == ',')) at++
    }

    /** The letter that comes next, if one does. */
    fun letter(): Char? {
        skipSpace()
        return text.getOrNull(at)?.takeIf { it.isLetter() }?.also { at++ }
    }

    val hasNumber: Boolean get() {
        skipSpace()
        return at < text.length && !text[at].isLetter()
    }

    fun number(): Double? {
        skipSpace()
        val match = NUMBER.matchAt(text, at) ?: return null
        at = match.range.last + 1
        return parseDouble(match.value.removePrefix("+"))
    }

    /** One digit, 0 or 1, that can stand right before the next number. */
    fun flag(): Boolean? {
        skipSpace()
        val digit = text.getOrNull(at)?.takeIf { it == '0' || it == '1' } ?: return null
        at++
        return digit == '1'
    }

    fun all(): List<Double> = generateSequence { number() }.toList()

    private companion object {
        val NUMBER = Regex("""[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?""")
    }
}

/** The outlines that the `d` of a path draws, up to where it stops making sense. */
internal fun svgPath(text: String): List<Contour> = SvgPathReader(NumberReader(text)).read()

private class SvgPathReader(private val numbers: NumberReader) {
    private val contours = ArrayList<Contour>()
    private var pieces = ArrayList<Piece>()
    private var start = RealPoint.ZERO
    private var at = RealPoint.ZERO

    /** The last control point, and the command it is from. */
    private var control = RealPoint.ZERO
    private var before = ' '
    private var isRelative = false

    fun read(): List<Contour> {
        while (true) {
            val command = numbers.letter() ?: break
            isRelative = command.isLowerCase()
            if (!run(command.uppercaseChar())) break
        }
        finish(isClosed = false)
        return contours
    }

    /** Does one command as often as there are numbers for it, and says whether these made sense. */
    private fun run(command: Char): Boolean {
        if (command == 'Z') close()
        // More points after a move are lines.
        var kind = command
        while (command != 'Z' && numbers.hasNumber) {
            if (!draw(kind)) return false
            before = kind
            if (kind == 'M') kind = 'L'
        }
        return true
    }

    private fun finish(isClosed: Boolean) {
        if (pieces.isNotEmpty()) contours += Contour(pieces, isClosed)
        pieces = ArrayList()
    }

    private fun close() {
        line(start)
        finish(isClosed = true)
        at = start
        before = 'Z'
    }

    private fun line(to: RealPoint) {
        if (to != at) pieces += Piece.Straight(at, to)
        at = to
    }

    private fun point(): RealPoint? {
        val (x, y) = (numbers.number() ?: return null) to (numbers.number() ?: return null)
        return RealPoint(x, y).let { if (isRelative) at + it else it }
    }

    private fun points(count: Int): List<RealPoint>? = List(count) { point() ?: return null }

    private fun draw(kind: Char): Boolean {
        when (kind) {
            'M' -> {
                val to = point() ?: return false
                finish(isClosed = false)
                at = to
                start = to
            }
            'L' -> line(point() ?: return false)
            'H' -> numbers.number()?.let { line(RealPoint(if (isRelative) at.x + it else it, at.y)) }
            'V' -> numbers.number()?.let { line(RealPoint(at.x, if (isRelative) at.y + it else it)) }
            'A' -> return arc()
            else -> return curve(kind)
        }
        return true
    }

    private fun curve(kind: Char): Boolean {
        val count = COUNTS[kind] ?: return false
        val points = points(count) ?: return false
        val mirrored = if (before in (if (kind in "CS") "CS" else "QT")) at * 2.0 - control else at
        when (kind) {
            'C' -> cubic(points[0], points[1], points[2])
            'S' -> cubic(mirrored, points[0], points[1])
            'Q' -> quadratic(points[0], points[1])
            else -> quadratic(mirrored, points[0])
        }
        return true
    }

    private fun cubic(first: RealPoint, second: RealPoint, end: RealPoint) {
        pieces += Piece.Curved(Bezier(at, first, second, end))
        control = second
        at = end
    }

    private fun quadratic(middle: RealPoint, end: RealPoint) {
        cubic(at + (middle - at) * TWO_THIRDS, end + (middle - end) * TWO_THIRDS, end)
        control = middle
    }

    private fun arc(): Boolean {
        val (radii, turn) = (List(2) { abs(numbers.number() ?: return false) }) to (numbers.number() ?: return false)
        val (isLarge, isGrowing) = (numbers.flag() ?: return false) to (numbers.flag() ?: return false)
        val to = point() ?: return false
        if (to == at) return true
        if (radii.any { it == 0.0 }) {
            line(to)
        } else {
            val axes = Placing.turn(turn).after(Placing.scale(radii[0], radii[1]))
            pieces += arc(to, axes, isLarge != isGrowing, isGrowing)
            at = to
        }
        return true
    }

    /** The part up to [to] of an ellipse with the radii [axes]. These grow until it reaches where they are too short. */
    private fun arc(to: RealPoint, axes: Placing, isLeft: Boolean, isGrowing: Boolean): Piece {
        val way = (at - to) * HALF
        // Half the way as it is on a circle of radius 1.
        val half = RealPoint(way.dot(axes.x) / axes.x.squaredLength, way.dot(axes.y) / axes.y.squaredLength)
        val growth = max(1.0, half.length)
        val reach = sqrt(max(0.0, growth * growth / half.squaredLength - 1)) * (if (isLeft) 1 else -1)
        val middle = RealPoint(half.y, -half.x) * reach
        val center = (at + to) * HALF + axes.ofWay(middle)
        val (start, end) = half - middle to -half - middle
        val first = atan2(start.y, start.x)
        val sweep = (atan2(end.y, end.x) - first).mod(2 * PI).let { if (isGrowing) it else it - 2 * PI }
        return Piece.Round(center, axes.x * growth, axes.y * growth, first, sweep)
    }

    private companion object {
        val COUNTS = mapOf('C' to 3, 'S' to 2, 'Q' to 2, 'T' to 1)
        const val TWO_THIRDS = 2.0 / 3.0
        const val HALF = 0.5
    }
}

/**
 * The shapes of [path], which is written as the `d` of a path in an SVG file. The point [origin] of the path becomes the origin of the
 * design, and a unit of the path is [DrawingUse.scale] millimetres.
 */
fun readSvgPath(path: String, use: DrawingUse, origin: RealPoint = RealPoint.ZERO): List<Graphic> {
    val maker = ShapeMaker(use)
    val placing = Placing.scale(use.unit, use.unit).after(Placing(at = -origin))
    val contours = svgPath(path).map { it.placed(placing) }
    if (use.isOutline) contours.forEach { maker.lines(it, "") } else maker.area(contours, "", isEvenOdd = false)
    return maker.shapes.map { it.graphic }
}
