package dittotrace.schematic

import dittotrace.drawing.Fill
import dittotrace.drawing.Margins
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.geometry.Box
import dittotrace.geometry.Point

/** A text that is broken into lines to stay between two corners of a box, [margins] in from its sides. */
data class TextBoxContent(
    val content: StyledText,
    val start: Point,
    val end: Point,
    val margins: Margins,
    val stroke: Stroke = Stroke(),
    val fill: Fill = Fill.NONE,
) {
    val box: Box get() = Box.ofCorners(start, end)
}
