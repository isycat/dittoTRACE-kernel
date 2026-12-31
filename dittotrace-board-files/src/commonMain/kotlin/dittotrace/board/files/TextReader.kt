package dittotrace.board.files

import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.DrawnText
import dittotrace.drawing.Figure
import dittotrace.drawing.LineStyle
import dittotrace.drawing.Margins
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.files.KicadReader
import dittotrace.files.Word
import dittotrace.files.angle
import dittotrace.files.anyText
import dittotrace.files.effects
import dittotrace.files.flagOr
import dittotrace.files.int
import dittotrace.files.length
import dittotrace.files.lists
import dittotrace.files.onlyAngle
import dittotrace.files.onlyFlag
import dittotrace.files.onlyPoint
import dittotrace.files.parts
import dittotrace.files.point
import dittotrace.files.stroke
import dittotrace.files.unexpected
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.fracture
import dittotrace.geometry.normalized
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.model.withBracedOverbars
import dittotrace.syntax.Token
import dittotrace.syntax.int

/** The size of texts whose file says how they are written, but not how big. */
private val SIZE_IN_EFFECTS = Point(1_524_000, 1_524_000)

/** The margin of a text box whose file gives none, by the size of the text. */
private const val USUAL_MARGIN = 0.75

/** Reads how a text is written, on top of [plain]. Null stands for no word on whether it shows. */
private fun KicadReader.boardEffects(plain: StyledText): Pair<StyledText, Boolean?> {
    val text = if (version < Versions.BRACED_OVERBARS) withBracedOverbars(plain.text) else plain.text
    val start = StyledText(text, plain.format.copy(size = SIZE_IN_EFFECTS, thickness = 0, isMirrored = false), plain.link)
    return effects(start, boldIsWider = version < Versions.BOLD_AS_SAID)
}

/**
 * Reads the rest of a text. One that is [inFrame] has its place in the frame of the footprint being read; its angle is
 * that on the board, as in all files.
 */
private fun KicadReader.endsKnockedOut(): Boolean {
    if (next() == Token.CLOSE) return false
    if (word != Word.KNOCKOUT) unexpected()
    close()
    return true
}

private fun KicadReader.readEffects(parts: TextParts) {
    val (content, isVisible) = boardEffects(parts.content)
    parts.content = content
    parts.isVisible = isVisible ?: parts.isVisible
    parts.isVisibilitySaid = parts.isVisibilitySaid || isVisible != null
}

internal fun KicadReader.textParts(text: String, frame: ReadFrame, inFrame: Boolean = frame.footprint != null, layer: Layer): TextParts {
    val parts = TextParts(ItemHead(this), StyledText(text, USUAL_TEXT.copy(isKeptUpright = inFrame)), layer = layer)
    var angle = Angle.ZERO
    fun setUpright(isUpright: Boolean) {
        parts.content = parts.content.copy(format = parts.content.format.copy(isKeptUpright = isUpright))
    }
    parts {
        when (it) {
            Word.AT -> {
                parts.at = point()
                while (next() != Token.CLOSE) {
                    when {
                        token == Token.NUMBER -> angle = Angle(currentDouble())
                        word == Word.UNLOCKED && inFrame -> setUpright(false)
                        else -> unexpected()
                    }
                }
            }
            Word.LAYER -> {
                parts.layer = layer(frame)
                parts.isKnockout = endsKnockedOut()
            }
            Word.HIDE -> {
                parts.isVisible = !flagOr(true)
                parts.isVisibilitySaid = true
            }
            Word.UNLOCKED -> setUpright(!flagOr(true))
            Word.EFFECTS -> readEffects(parts)
            Word.RENDER_CACHE -> parts.drawn = drawnText()
            else -> if (!parts.head.read(it)) unexpected()
        }
    }
    angle = angle.normalized()
    if (inFrame) angle = frame.toFrame(angle)
    parts.content = parts.content.copy(format = parts.content.format.copy(angle = angle))
    return parts
}

/** What a text says, where names of what it stands for were written in another way once. */
internal fun withoutOldNames(text: String): String = text.replace("%V", "\${VALUE}").replace("%R", "\${REFERENCE}")

internal fun KicadReader.boardText(frame: ReadFrame): BoardText {
    next()
    val isLocked = word == Word.LOCKED
    if (isLocked) next()
    val parts = textParts(withoutOldNames(currentAnyText()), frame, layer = Layer.FRONT_SILK)
    if (isLocked) parts.head.isLocked = true
    return parts.text()
}

private fun KicadReader.currentAnyText(): String {
    if (token == Token.OPEN || token == Token.CLOSE || token == Token.END) fail("a text is needed here")
    return currentText()
}

private fun KicadReader.drawnText(): DrawnText {
    val text = anyText()
    val angle = angle()
    val polygons = mutableListOf<Polyline>()
    lists {
        if (it != Word.POLYGON) unexpected()
        val contours = mutableListOf<Polyline>()
        lists { part ->
            if (part != Word.PTS) unexpected()
            contours += outline()
        }
        if (contours.size <= 1) {
            polygons += contours
        } else {
            PolygonSet(mutableListOf(Polygon(contours))).apply {
                fracture()
                polygons += this.polygons.map { polygon -> polygon.outline }
            }
        }
    }
    return DrawnText(text, angle, polygons)
}

/** Reads a text box, or a cell of a table, whose columns and rows go to [span]. */
internal fun KicadReader.textBox(frame: ReadFrame, span: ((Int, Int) -> Unit)? = null): BoardTextBox {
    val head = ItemHead(this)
    next()
    if (word == Word.LOCKED) {
        head.isLocked = true
        next()
    }
    var content = StyledText(currentAnyText(), USUAL_TEXT)
    var start = Point.ZERO
    var end = Point.ZERO
    var line: Polyline? = null
    var angle = Angle.ZERO
    var stroke = Stroke(-1, LineStyle.SOLID)
    var hasBorder: Boolean? = null
    var margins: Margins? = null
    var layer = Layer.FRONT_SILK
    var isKnockout = false
    var drawn: DrawnText? = null
    parts {
        when (it) {
            Word.START -> start = onlyPoint()
            Word.END -> end = onlyPoint()
            Word.PTS -> line = outline()
            Word.ANGLE -> angle = onlyAngle()
            Word.STROKE -> stroke = stroke(stroke).let { it.copy(width = maxOf(0, it.width)) }
            Word.BORDER -> hasBorder = onlyFlag()
            Word.MARGINS -> {
                margins = Margins(length(), length(), length(), length())
                close()
            }
            Word.LAYER -> layer = onlyLayer(frame)
            Word.KNOCKOUT -> isKnockout = onlyFlag()
            Word.SPAN -> {
                (span ?: unexpected())(int(), int())
                close()
            }
            Word.EFFECTS -> content = boardEffects(content).first
            Word.RENDER_CACHE -> drawn = drawnText()
            else -> if (!head.read(it)) unexpected()
        }
    }
    if (version < Versions.BORDER_FLAGS) hasBorder = stroke.width >= 0
    val usualMargin = (stroke.width / 2.0).rounded() + (content.format.size.y * USUAL_MARGIN).rounded()
    return BoardTextBox(
        head.id,
        content.copy(format = content.format.copy(angle = angle)),
        line?.let { Figure.Polygon(it) } ?: Figure.Rectangle(start, end),
        margins ?: Margins(usualMargin),
        layer,
        hasBorder ?: true,
        stroke,
        isKnockout,
        drawn,
        head.isLocked,
        head.properties,
    )
}
