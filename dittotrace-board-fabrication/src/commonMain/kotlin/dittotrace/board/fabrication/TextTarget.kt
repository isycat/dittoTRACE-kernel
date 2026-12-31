package dittotrace.board.fabrication

import dittotrace.drawing.TextFormat
import dittotrace.geometry.Point

/** Something to draw on that keeps the words of a text beside the shapes of its letters. */
internal interface TextTarget {
    fun words(text: String, at: Point, format: TextFormat)
}
