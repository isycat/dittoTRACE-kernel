package dittotrace.drawing

import dittotrace.geometry.Angle
import dittotrace.geometry.Flip
import dittotrace.geometry.Point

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

    fun mirrored(center: Point, flip: Flip): Graphic {
        val mirrored = copy(figure = figure.mirrored(center, flip))
        return if (figure is Figure.Arc) mirrored.copy(startEnding = endEnding, endEnding = startEnding) else mirrored
    }
}

/** A text and how it is written. [link] is where a click on it leads. */
data class StyledText(val text: String, val format: TextFormat, val link: String = "")
