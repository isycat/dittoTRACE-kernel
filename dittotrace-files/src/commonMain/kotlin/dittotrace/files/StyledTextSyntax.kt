package dittotrace.files

import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.drawing.VerticalAlign
import dittotrace.geometry.Point
import dittotrace.syntax.Token

/** Reads how a text is written, on top of [plain], and gives it with whether the text shows, where the file says so. */
fun KicadReader.effects(plain: StyledText, boldIsWider: Boolean): Pair<StyledText, Boolean?> {
    var format = plain.format.copy(horizontal = HorizontalAlign.CENTER, vertical = VerticalAlign.CENTER)
    var link = plain.link
    var isVisible: Boolean? = null
    while (next() != Token.CLOSE) {
        val isList = token == Token.OPEN
        if (isList) next()
        when (word) {
            Word.FONT -> format = font(format)
            Word.JUSTIFY -> format = justification(format)
            Word.HREF -> link = onlyText()
            Word.HIDE -> isVisible = isList && !flagOrBare()
            else -> unexpected()
        }
    }
    return StyledText(plain.text, if (boldIsWider) format.withoutBoldThickness() else format, link) to isVisible
}

private fun KicadReader.font(plain: TextFormat): TextFormat {
    var format = plain
    while (next() != Token.CLOSE) {
        // A word without brackets means that it is so.
        val isList = token == Token.OPEN
        if (isList) next()
        format = when (word) {
            Word.FACE -> format.copy(face = onlyText())
            Word.SIZE -> onlyPoint().let { format.copy(size = Point(it.y, it.x)) }
            Word.THICKNESS -> format.copy(thickness = onlyLength())
            Word.BOLD -> format.copy(isBold = !isList || flagOrBare())
            Word.ITALIC -> format.copy(isItalic = !isList || flagOrBare())
            Word.COLOR -> format.copy(color = onlyColor())
            Word.LINE_SPACING -> format.copy(lineSpacing = double().also { close() })
            else -> unexpected()
        }
    }
    return format
}

private fun KicadReader.justification(plain: TextFormat): TextFormat {
    var format = plain
    while (next() != Token.CLOSE) {
        format = when (word) {
            Word.LEFT -> format.copy(horizontal = HorizontalAlign.LEFT)
            Word.RIGHT -> format.copy(horizontal = HorizontalAlign.RIGHT)
            Word.TOP -> format.copy(vertical = VerticalAlign.TOP)
            Word.BOTTOM -> format.copy(vertical = VerticalAlign.BOTTOM)
            Word.MIRROR -> format.copy(isMirrored = true)
            else -> unexpected()
        }
    }
    return format
}
