package dittotrace.schematic.files

import dittotrace.drawing.Fill
import dittotrace.drawing.Margins
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.files.KicadReader
import dittotrace.files.Word
import dittotrace.files.effects
import dittotrace.files.fill
import dittotrace.files.length
import dittotrace.files.onlyAngle
import dittotrace.files.onlyPoint
import dittotrace.files.point
import dittotrace.files.stroke
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.maths.rounded
import dittotrace.schematic.TextBoxContent
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.list

/** Collects what a list says of a text box or a cell. The lists it does not know are for the caller to read. */
internal class TextBoxReader(private val reader: KicadReader, text: String, private val isUpsideDown: Boolean) {
    private var content = StyledText(text, PLAIN_TEXT)
    private var at = Point.ZERO
    private var end: Point? = null
    private var size: Point? = null
    private var margins: Margins? = null
    private var stroke = PLAIN_STROKE
    private var fill = Fill.NONE

    /** Reads a list that says something of the box; false for any other. */
    fun part(word: Word): Boolean {
        when (word) {
            Word.START -> at = point()
            Word.END -> end = point()
            Word.AT -> {
                val place = reader.point()
                at = if (isUpsideDown) Point(place.x, -place.y) else place
                content = content.copy(format = content.format.copy(angle = reader.onlyAngle()))
            }
            Word.SIZE -> size = point()
            Word.STROKE -> stroke = reader.stroke(PLAIN_STROKE)
            Word.FILL -> fill = reader.fill()
            Word.MARGINS -> {
                margins = Margins(reader.length(), reader.length(), reader.length(), reader.length())
                reader.close()
            }
            Word.EFFECTS -> content = reader.schematicEffects(content).first
            else -> return false
        }
        return true
    }

    private fun point() = reader.onlyPoint().let { if (isUpsideDown) Point(it.x, -it.y) else it }

    fun box(): TextBoxContent {
        val corner = end ?: size?.let { at + it } ?: reader.fail("a text box has a size")
        val height = content.format.size.y
        val plain = if (isUpsideDown) {
            (height * LIBRARY_MARGIN).rounded()
        } else {
            (stroke.width / 2.0).rounded() + (height * SHEET_MARGIN).rounded()
        }
        val isOutline = !isUpsideDown && fill.kind == Fill.Kind.OUTLINE
        return TextBoxContent(
            content,
            at,
            corner,
            margins ?: Margins(plain),
            stroke,
            if (isOutline) Fill(Fill.Kind.COLOR, stroke.color) else fill,
        )
    }

    private companion object {
        const val LIBRARY_MARGIN = 0.8
        const val SHEET_MARGIN = 0.75
    }
}

/** Writes the place, size and margins of a box. */
internal fun SyntaxWriter.boxPlace(box: TextBoxContent, isUpsideDown: Boolean) {
    val up = if (isUpsideDown) -1 else 1
    val size = box.end - box.start
    list("at") {
        units(box.start.x, PLACES)
        units(up * box.start.y, PLACES)
        tenDigits(box.content.format.angle.degrees)
    }
    list("size") {
        units(size.x, PLACES)
        units(up * size.y, PLACES)
    }
    list("margins") {
        units(box.margins.left, PLACES)
        units(box.margins.top, PLACES)
        units(box.margins.right, PLACES)
        units(box.margins.bottom, PLACES)
    }
}

/** Reads a place and an angle that are the rest of a list. */
internal inline fun KicadReader.placeAndAngle(take: (Point, Angle) -> Unit) {
    val at = point()
    take(at, onlyAngle())
}

internal fun SyntaxWriter.place(at: Point, angle: Angle): Unit = list("at") {
    units(at.x, PLACES)
    units(at.y, PLACES)
    tenDigits(angle.degrees)
}

internal fun SyntaxWriter.place(name: String, at: Point): Unit = list(name) {
    units(at.x, PLACES)
    units(at.y, PLACES)
}

internal fun SyntaxWriter.boxLook(box: TextBoxContent, stroke: Stroke?) {
    stroke?.let { stroke(it, PLACES) }
    fill(box.fill)
    effects(box.content, PLACES)
}
