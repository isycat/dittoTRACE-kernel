package dittotrace.drawing.format

import dittotrace.drawing.Color
import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.Graphic
import dittotrace.drawing.LineEnding
import dittotrace.drawing.LineStyle
import dittotrace.drawing.Stroke
import dittotrace.geometry.Point
import dittotrace.yaml.LineValues
import dittotrace.yaml.ValueKind

/** How a line is drawn. Where nothing is said it is 0 wide and has the [usualStyle]. */
class StrokeWords(form: Words, private val usualStyle: LineStyle, prefix: String = "") {
    private val width = form.length("${prefix}width")
    private val style = form.word("${prefix}style", ValueKind.choice(LineStyle.entries))
    private val color = form.word("${prefix}color", COLOR)

    fun set(values: LineValues, stroke: Stroke) {
        values.say(width, stroke.width, 0)
        values.say(style, stroke.style, usualStyle)
        values.say(color, stroke.color, Color.UNSPECIFIED)
    }

    fun get(values: LineValues): Stroke = Stroke(values[width] ?: 0, values[style] ?: usualStyle, values[color] ?: Color.UNSPECIFIED)
}

/** What an open line ends in, on the end that [name] is for. */
class EndingWords(form: Words, name: String) {
    private val style = form.word(name, ValueKind.choice(LineEnding.Style.entries))
    private val size = form.word("$name-size", ValueKind.PLACE)
    private val stroke = StrokeWords(form, LineStyle.DEFAULT, "$name-")

    fun set(values: LineValues, ending: LineEnding) {
        values.say(style, ending.style, LineEnding.Style.NONE)
        values.say(size, Point(ending.length, ending.width), Point.ZERO)
        stroke.set(values, ending.stroke)
    }

    fun get(values: LineValues): LineEnding {
        val size = values[size] ?: Point.ZERO
        val ending = LineEnding(values[style] ?: LineEnding.Style.NONE, size.x, size.y, stroke.get(values))
        return if (ending == LineEnding.NONE) LineEnding.NONE else ending
    }
}

/** What a shape is filled with: `filled` in the colour of its outline, or `fill` and another kind. */
class FillWords(form: Words) {
    private val isFilled = form.flag("filled")
    private val kind = form.word("fill", ValueKind.choice(Fill.Kind.entries - Fill.Kind.NONE - Fill.Kind.OUTLINE))
    private val color = form.word("fill-color", COLOR)

    fun set(values: LineValues, fill: Fill) {
        values.say(isFilled, fill.kind == Fill.Kind.OUTLINE)
        if (fill.kind != Fill.Kind.OUTLINE) values.say(kind, fill.kind, Fill.Kind.NONE)
        values.say(color, fill.color, Color.UNSPECIFIED)
    }

    fun get(values: LineValues): Fill = Fill(
        values[kind] ?: if (isFilled in values) Fill.Kind.OUTLINE else Fill.Kind.NONE,
        values[color] ?: Color.UNSPECIFIED,
    )
}

/** How a figure is drawn: its line, what that ends in, and what is inside. */
class GraphicWords(form: Words, kind: FigureKind, usualStyle: LineStyle) {
    private val stroke = StrokeWords(form, usualStyle)
    private val fill = FillWords(form)
    private val start = if (kind.canBeOpen) EndingWords(form, "start") else null
    private val end = if (kind.canBeOpen) EndingWords(form, "end") else null

    fun set(values: LineValues, graphic: Graphic) {
        stroke.set(values, graphic.stroke)
        fill.set(values, graphic.fill)
        start?.set(values, graphic.startEnding)
        end?.set(values, graphic.endEnding)
    }

    fun get(values: LineValues, figure: Figure): Graphic = Graphic(
        figure,
        stroke.get(values),
        fill.get(values),
        start?.get(values) ?: LineEnding.NONE,
        end?.get(values) ?: LineEnding.NONE,
    )
}
