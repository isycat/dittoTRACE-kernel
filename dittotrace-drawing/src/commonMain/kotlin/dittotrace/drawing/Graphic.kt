package dittotrace.drawing

import dittotrace.geometry.Angle
import dittotrace.geometry.Flip
import dittotrace.geometry.Point
import dittotrace.geometry.Segment

/** A shape as it is drawn: its geometry, its outline, its inside, and what an open one ends in. */
data class Graphic(
    val figure: Figure,
    val stroke: Stroke = Stroke(),
    val fill: Fill = Fill.NONE,
    val startEnding: LineEnding = LineEnding.NONE,
    val endEnding: LineEnding = LineEnding.NONE,
) {
    fun moved(offset: Point): Graphic = copy(figure = figure.moved(offset))

    fun rotated(center: Point, angle: Angle, error: Int): Graphic = copy(figure = figure.rotated(center, angle, error))

    fun mirrored(center: Point, flip: Flip): Graphic = mirroredTo(figure.mirrored(center, flip))

    fun mirrored(axis: Segment, error: Int): Graphic = mirroredTo(figure.mirrored(axis, error))

    private fun mirroredTo(mirrored: Figure): Graphic = if (figure is Figure.Arc) {
        copy(figure = mirrored, startEnding = endEnding, endEnding = startEnding)
    } else {
        copy(figure = mirrored)
    }
}

/** A text and how it is written. [link] is where a click on it leads. */
data class StyledText(val text: String, val format: TextFormat, val link: String = "")
