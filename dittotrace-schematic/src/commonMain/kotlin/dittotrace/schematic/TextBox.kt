package dittotrace.schematic

import dittotrace.drawing.Fill
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.geometry.Box
import dittotrace.geometry.Point

data class Margins(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    constructor(all: Int) : this(all, all, all, all)
}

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
