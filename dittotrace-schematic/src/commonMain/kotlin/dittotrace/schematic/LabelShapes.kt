package dittotrace.schematic

import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.rotated
import dittotrace.maths.rounded

/** Half the width of the mark of a directive label. */
const val DIRECTIVE_MARK: Int = 5080

/** How far the box of a hierarchical label goes past its point, as far as the mark there when nothing is connected. */
private const val LOOSE_MARK = 3048

/** Room between the text of a global label and its outline. */
private const val OUTLINE_GAP = 3

/** [p] turned from the way it is for a label that goes left. */
private fun Spin.turn(p: Point): Point = when (this) {
    Spin.LEFT -> p
    Spin.UP -> Point(-p.y, p.x)
    Spin.RIGHT -> -p
    Spin.BOTTOM -> Point(p.y, -p.x)
}

private val Label.height: Int get() = content.format.size.y

/** How far the text of the label stands off its line. */
fun Label.textOffset(style: DrawingStyle): Int = (style.textOffset * height).rounded()

/** Where the text of the label is drawn, from its point. */
fun Label.textShift(style: DrawingStyle): Point = when (kind) {
    Label.Kind.LOCAL, Label.Kind.DIRECTIVE -> {
        val distance = textOffset(style) + content.format.penWidth(if (kind == Label.Kind.DIRECTIVE) style.lineWidth else 0)
        if (spin == Spin.UP || spin == Spin.BOTTOM) Point(-distance, 0) else Point(0, -distance)
    }
    Label.Kind.GLOBAL -> {
        val point = if (shape == LabelShape.OUTPUT || shape == LabelShape.PASSIVE) 0 else height * 3 / 4
        val along = (style.labelMargin * height).rounded() + point
        val down = (height * CAPITALS_SINK).toInt()
        when (spin) {
            Spin.LEFT -> Point(-along, down)
            Spin.UP -> Point(down, -along)
            Spin.RIGHT -> Point(along, down)
            Spin.BOTTOM -> Point(down, along)
        }
    }
    Label.Kind.HIERARCHICAL -> spin.turn(Point(-textOffset(style) - content.format.size.x, 0))
}

/** How far the middle of capital letters is above the middle of the line, as a share of their height. */
private const val CAPITALS_SINK = 0.0715

/** The corners of the outline of a global label or the marks of others, about its point. [width] is that of its text. */
fun Label.outline(style: DrawingStyle, width: Int): List<Point> = when (kind) {
    Label.Kind.LOCAL -> emptyList()
    Label.Kind.GLOBAL -> globalOutline(style, width)
    Label.Kind.HIERARCHICAL -> flagOutline(shape, spin, height)
    Label.Kind.DIRECTIVE -> directiveOutline()
}.map { at + it }

private fun Label.globalOutline(style: DrawingStyle, width: Int): List<Point> {
    val margin = (style.labelMargin * height).rounded()
    val half = height / 2 + margin
    val pen = content.format.penWidth()
    val x = width + 2 * margin + pen + OUTLINE_GAP
    val y = half + pen + OUTLINE_GAP
    val isIn = shape == LabelShape.INPUT || shape == LabelShape.BIDIRECTIONAL || shape == LabelShape.TRI_STATE
    val isOut = shape == LabelShape.OUTPUT || shape == LabelShape.BIDIRECTIONAL || shape == LabelShape.TRI_STATE
    val near = if (isIn) -half else 0
    val far = near - x
    val tip = if (isOut) far - half else far
    return points(0, 0, near, -y, far, -y, tip, 0, far, y, near, y, 0, 0).turned(spin)
}

/** The flag that hierarchical labels and the pins of sheets have, about its point. [height] is that of their text. */
fun flagOutline(shape: LabelShape, spin: Spin, height: Int): List<Point> {
    val half = height / 2
    val points = when (shape) {
        LabelShape.INPUT -> points(0, 0, -1, -1, -2, -1, -2, 1, -1, 1, 0, 0)
        LabelShape.OUTPUT -> points(-2, 0, -1, 1, 0, 1, 0, -1, -1, -1, -2, 0)
        LabelShape.BIDIRECTIONAL, LabelShape.TRI_STATE -> points(0, 0, -1, -1, -2, 0, -1, 1, 0, 0)
        else -> points(0, -1, -2, -1, -2, 1, 0, 1, 0, -1)
    }.turned(spin)
    return points.map { it * half }
}

private fun Label.directiveOutline(): List<Point> {
    val end = pinLength
    val size = DIRECTIVE_MARK
    return when (shape) {
        LabelShape.DOT, LabelShape.ROUND -> {
            val radius = if (shape == LabelShape.DOT) (size * DOT_SHARE).rounded() else size
            points(0, 0, 0, end - radius, 0, end, -size, end, 0, end, size, end + radius)
        }
        LabelShape.DIAMOND -> rhombus(end, 2 * size, size)
        LabelShape.RECTANGLE -> (size * RECTANGLE_SHARE).rounded().let { rectangle(end, 2 * it, it) }
        else -> points()
    }.turned(spin)
}

/** A line up to a sign that reaches [across] to each side and [along] each way from its middle at [end]. */
private fun rhombus(end: Int, across: Int, along: Int) =
    points(0, 0, 0, end - along, -across, end, 0, end + along, across, end, 0, end - along, 0, 0)

private fun rectangle(end: Int, across: Int, along: Int): List<Point> {
    val (near, far) = end - along to end + along
    return points(0, 0, 0, near, -across, near, -across, far, across, far, across, near, 0, near, 0, 0)
}

private const val DOT_SHARE = 0.7
private const val RECTANGLE_SHARE = 0.8

private fun points(vararg xy: Int) = List(xy.size / 2) { Point(xy[2 * it], xy[2 * it + 1]) }

private fun List<Point>.turned(spin: Spin) = map { spin.turn(it) }

/** The box of the label without its fields. [text] is the box of its text at its point, before that is turned. */
fun Label.body(style: DrawingStyle, text: Box): Box {
    val pen = content.format.penWidth()
    return when (kind) {
        Label.Kind.LOCAL ->
            text.moved(Point(0, -textOffset(style))).inflated(pen).rotated(at, content.format.angle).merged(at)
        Label.Kind.HIERARCHICAL -> {
            val thick = height + pen + textOffset(style)
            val long = text.width.toInt() + thick
            Box.ofCorners(spin.turn(Point(LOOSE_MARK, -thick / 2)), spin.turn(Point(LOOSE_MARK - long, thick - thick / 2))).moved(at)
        }
        else -> outline(style, text.width.toInt()).fold(Box.EMPTY) { box, p -> box.merged(p) }.inflated(pen / 2)
    }
}
