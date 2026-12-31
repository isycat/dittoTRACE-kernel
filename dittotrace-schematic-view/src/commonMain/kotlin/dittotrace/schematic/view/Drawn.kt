package dittotrace.schematic.view

import dittotrace.drawing.Color
import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Box
import dittotrace.geometry.Point

/**
 * What something drawn is a part of. It has the colour of that where it has none of its own. Each layer covers those before it.
 */
enum class Layer {
    NOTE_BACKGROUND,
    SHEET_BACKGROUND,
    SYMBOL_BACKGROUND,
    PICTURE,
    SHEET,
    SYMBOL,
    PIN,
    BUS,
    WIRE,
    NOTE,
    SHEET_FIELD,
    SHEET_PIN,
    SHEET_NAME,
    SHEET_FILE,
    LOCAL_LABEL,
    GLOBAL_LABEL,
    HIERARCHICAL_LABEL,
    NO_CONNECT,
    JUNCTION,
    RULE_AREA,
    DIRECTIVE_LABEL,
    PAGE_REFERENCES,
    PIN_NAME,
    PIN_NUMBER,
    FIELD,
    VALUE,
    REFERENCE,
    NOT_FITTED,
    NOT_SIMULATED,
}

/** One of the things an item is drawn with. What [isDimmed] belongs to something that is not fitted. */
sealed interface Drawn {
    val layer: Layer
    val isDimmed: Boolean

    /** Lines, the inside of an outline, or both. The width of the lines is set; only one below 0 is not to be drawn. */
    data class Shape(override val layer: Layer, val graphic: Graphic, override val isDimmed: Boolean = false) : Drawn

    /** A text whose variables are filled in. Its [format] has the width of the pen. */
    data class Text(
        override val layer: Layer,
        val text: String,
        val at: Point,
        val format: TextFormat,
        override val isDimmed: Boolean = false,
    ) : Drawn

    data class Picture(val picture: dittotrace.schematic.Picture, val size: Point) : Drawn {
        override val layer: Layer get() = Layer.PICTURE
        override val isDimmed: Boolean get() = false
    }
}

/** Collects what one item is drawn with. */
internal class Sketch(val isDimmed: Boolean = false) {
    val parts = ArrayList<Drawn>()

    fun add(layer: Layer, graphic: Graphic) {
        parts += Drawn.Shape(layer, graphic, isDimmed)
    }

    fun add(layer: Layer, figure: Figure, stroke: Stroke, fill: Fill = Fill.NONE) = add(layer, Graphic(figure, stroke, fill))

    fun line(layer: Layer, a: Point, b: Point, stroke: Stroke) = add(layer, Figure.Segment(a, b), stroke)

    /** A figure without an outline. */
    fun area(layer: Layer, figure: Figure, color: Color = Color.UNSPECIFIED) = add(layer, figure, NO_LINE.copy(color = color), SOLID)

    fun area(layer: Layer, box: Box) = area(layer, Figure.Rectangle(box.origin, box.end))

    fun text(layer: Layer, text: String, at: Point, format: TextFormat) {
        if (text.isNotEmpty()) parts += Drawn.Text(layer, text, at, format, isDimmed)
    }

    private companion object {
        val NO_LINE = Stroke(width = -1)
        val SOLID = Fill(Fill.Kind.OUTLINE)
    }
}
