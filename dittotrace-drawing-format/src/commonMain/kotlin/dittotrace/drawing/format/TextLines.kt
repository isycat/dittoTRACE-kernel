package dittotrace.drawing.format

import dittotrace.drawing.Color
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.drawing.VerticalAlign
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.yaml.LineValues
import dittotrace.yaml.LineWriter
import dittotrace.yaml.ValueKind
import dittotrace.yaml.YamlWriter
import dittotrace.yaml.cleaned

/** Red, green, blue and how much covers: eight digits where that says it, and else each as a part of one. */
val COLOR: ValueKind<Color> = ValueKind(
    "colour",
    { color ->
        val digits = color.toHex()
        if (Color.parse(digits) == color) word(digits.drop(1).lowercase()) else word(PARTS).parts(color)
    },
    {
        if (skip(PARTS)) Color(number(), number(), number(), number()) else word().let { Color.parse("#$it") ?: fail("'$it' is no colour") }
    },
)

private const val PARTS = "parts"

private fun LineWriter.parts(color: Color) = number(color.red).number(color.green).number(color.blue).number(color.alpha)

/** How a text looks. Forms with texts share these words. */
class TextWords(form: Words, private val usual: TextFormat) {
    private val angle = form.word("turned", ValueKind.ANGLE)
    private val size = form.length("size")
    private val wideSize = form.word("sized", ValueKind.PLACE)
    private val thickness = form.length("thickness")
    private val lineSpacing = form.number("spacing")
    private val left = form.flag("left")
    private val right = form.flag("right")
    private val top = form.flag("top")
    private val bottom = form.flag("bottom")
    private val isBold = form.flag("bold")
    private val isItalic = form.flag("italic")
    private val isMirrored = form.flag("mirrored")
    private val isOneLine = form.flag("one-line")
    private val isOtherWayUp = form.flag(if (usual.isKeptUpright) "turns-over" else "upright")
    private val color = form.word("color", COLOR)

    /** Says what of the [format] of a text is not [usual], but for its font. */
    fun set(values: LineValues, format: TextFormat) {
        val turn = format.angle.cleaned()
        if (turn != Angle.ZERO) values[angle] = turn
        if (format.size.x == format.size.y) values.say(size, format.size.x, usual.size.x) else values[wideSize] = format.size
        values.say(thickness, format.thickness, usual.thickness)
        values.say(lineSpacing, format.lineSpacing, usual.lineSpacing)
        values.say(left, format.horizontal == HorizontalAlign.LEFT)
        values.say(right, format.horizontal == HorizontalAlign.RIGHT)
        values.say(top, format.vertical == VerticalAlign.TOP)
        values.say(bottom, format.vertical == VerticalAlign.BOTTOM)
        values.say(isBold, format.isBold)
        values.say(isItalic, format.isItalic)
        values.say(isMirrored, format.isMirrored)
        values.say(isOneLine, !format.isMultiline)
        values.say(isOtherWayUp, format.isKeptUpright != usual.isKeptUpright)
        values.say(color, format.color, Color.UNSPECIFIED)
    }

    fun format(values: LineValues, face: String?): TextFormat = TextFormat(
        values[wideSize] ?: values[size]?.let { Point(it, it) } ?: usual.size,
        face,
        values[thickness] ?: usual.thickness,
        values[angle] ?: Angle.ZERO,
        values[lineSpacing] ?: usual.lineSpacing,
        if (left in values) {
            HorizontalAlign.LEFT
        } else if (right in values) {
            HorizontalAlign.RIGHT
        } else {
            HorizontalAlign.CENTER
        },
        if (top in values) {
            VerticalAlign.TOP
        } else if (bottom in values) {
            VerticalAlign.BOTTOM
        } else {
            VerticalAlign.CENTER
        },
        isItalic in values,
        isBold in values,
        values[color] ?: Color.UNSPECIFIED,
        isMirrored in values,
        isOneLine !in values,
        usual.isKeptUpright != (isOtherWayUp in values),
    )
}

/** Writes the font and the link of a text. */
fun YamlWriter.face(content: StyledText) {
    content.format.face?.let { text("font", it) }
    if (content.link.isNotEmpty()) text("link", content.link)
}
