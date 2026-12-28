package dittotrace.board.format

import dittotrace.board.BoardText
import dittotrace.drawing.Color
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.drawing.VerticalAlign
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.model.Layer
import dittotrace.model.Uuid
import dittotrace.yaml.LineValues
import dittotrace.yaml.ValueKind
import dittotrace.yaml.cleaned

/** Red, green, blue and how much covers: eight digits where that says it, and else each as a part of one. */
internal val COLOR: ValueKind<Color> = ValueKind(
    "colour",
    { color ->
        val digits = color.toHex()
        if (Color.parse(digits) ==
            color
        ) {
            word(digits.drop(1).lowercase())
        } else {
            word("parts").number(color.red).number(color.green).number(color.blue).number(color.alpha)
        }
    },
    {
        if (skip("parts")) {
            Color(number(), number(), number(), number())
        } else {
            word().let {
                Color.parse("#$it") ?: fail("'$it' is no colour")
            }
        }
    },
)

/** How a text looks. Forms with texts share these words. */
internal class TextWords(form: Words) {
    private val angle = form.word("turned", ValueKind.ANGLE)
    private val layer = form.word("on", ValueKind.LAYER)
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
    private val turnsOver = form.flag("turns-over")
    private val color = form.word("color", COLOR)

    /** Says the [format] and the [own] layer of a text, where they are not [USUAL] or [usualLayer]. */
    fun set(values: LineValues, format: TextFormat, own: Layer, usualLayer: Layer) {
        val turn = format.angle.cleaned()
        if (turn != Angle.ZERO) values[angle] = turn
        values.say(layer, own, usualLayer)
        if (format.size.x == format.size.y) values.say(size, format.size.x, USUAL.size.x) else values[wideSize] = format.size
        values.say(thickness, format.thickness, USUAL.thickness)
        values.say(lineSpacing, format.lineSpacing, USUAL.lineSpacing)
        values.say(left, format.horizontal == HorizontalAlign.LEFT)
        values.say(right, format.horizontal == HorizontalAlign.RIGHT)
        values.say(top, format.vertical == VerticalAlign.TOP)
        values.say(bottom, format.vertical == VerticalAlign.BOTTOM)
        values.say(isBold, format.isBold)
        values.say(isItalic, format.isItalic)
        values.say(isMirrored, format.isMirrored)
        values.say(isOneLine, !format.isMultiline)
        values.say(turnsOver, !format.isKeptUpright)
        values.say(color, format.color, Color.UNSPECIFIED)
    }

    fun layer(values: LineValues, usual: Layer): Layer = values[layer] ?: usual

    fun format(values: LineValues, face: String?): TextFormat = TextFormat(
        values[wideSize] ?: values[size]?.let { Point(it, it) } ?: USUAL.size,
        face,
        values[thickness] ?: USUAL.thickness,
        values[angle] ?: Angle.ZERO,
        values[lineSpacing] ?: USUAL.lineSpacing,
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
        turnsOver !in values,
    )

    companion object {
        val USUAL = TextFormat(Point(1_000_000, 1_000_000), thickness = 150_000, isKeptUpright = true)
    }
}

/** `0,-1.4 turned 90 hidden`: where a text of a part stands and how it looks. */
internal object PartTextForm : Words() {
    val at = first("x,y", ValueKind.PLACE)
    val look = TextWords(this)
    val isKnockout = word("cut-out")
    val isHidden = word("hidden")
    val isLocked = word("locked")
    val id = word("id", ValueKind.ID)
}

/** Says where [text] stands and how it looks, but for its font, its link and its notes. */
internal fun LineValues.set(text: BoardText, isVisible: Boolean, id: Uuid?) {
    clear()
    this[PartTextForm.at] = text.at
    PartTextForm.look.set(this, text.content.format, text.layer, Layer.FRONT_SILK)
    say(PartTextForm.isKnockout, text.isKnockout)
    say(PartTextForm.isHidden, !isVisible)
    say(PartTextForm.isLocked, text.isLocked)
    this[PartTextForm.id] = id
}

internal fun LineValues.partText(id: Uuid, value: String, face: String?, link: String, notes: Map<String, String>): BoardText = BoardText(
    id,
    StyledText(value, PartTextForm.look.format(this, face), link),
    checkNotNull(this[PartTextForm.at]),
    PartTextForm.look.layer(this, Layer.FRONT_SILK),
    PartTextForm.isKnockout in this,
    null,
    PartTextForm.isLocked in this,
    notes,
)
