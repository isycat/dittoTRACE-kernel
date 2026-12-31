package dittotrace.files

import dittotrace.drawing.Color
import dittotrace.drawing.Fill
import dittotrace.drawing.LineEnding
import dittotrace.drawing.LineStyle
import dittotrace.drawing.Stroke
import dittotrace.maths.rounded
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.int
import dittotrace.syntax.list

private const val FULL = 255.0
private val LINE_STYLES = mapOf(
    Word.DEFAULT to LineStyle.DEFAULT,
    Word.SOLID to LineStyle.SOLID,
    Word.DASH to LineStyle.DASH,
    Word.DOT to LineStyle.DOT,
    Word.DASH_DOT to LineStyle.DASH_DOT,
    Word.DASH_DOT_DOT to LineStyle.DASH_DOT_DOT,
)
private val FILLS = Fill.Kind.entries.associateBy { Word.valueOf(it.name) }
private val ENDINGS = LineEnding.Style.entries.associateBy { Word.valueOf(it.name) }

fun SyntaxWriter.color(color: Color): Unit = list("color") {
    int((color.red * FULL).rounded())
    int((color.green * FULL).rounded())
    int((color.blue * FULL).rounded())
    number(color.alpha)
}

/** Reads a stroke. What the file does not say is as in [default]. */
fun KicadReader.stroke(default: Stroke): Stroke {
    var stroke = default
    lists {
        stroke = when (it) {
            Word.WIDTH -> stroke.copy(width = onlyLength())
            Word.TYPE -> stroke.copy(style = oneOf(LINE_STYLES).also { close() })
            Word.COLOR -> stroke.copy(color = onlyColor())
            else -> unexpected()
        }
    }
    return stroke
}

fun KicadReader.fill(): Fill {
    var fill = Fill.NONE
    lists {
        fill = when (it) {
            Word.TYPE -> fill.copy(kind = oneOf(FILLS).also { close() })
            Word.COLOR -> fill.copy(color = onlyColor())
            else -> unexpected()
        }
    }
    return fill
}

fun KicadReader.lineEnding(): LineEnding {
    var ending = LineEnding(oneOf(ENDINGS))
    lists {
        ending = when (it) {
            Word.LENGTH -> ending.copy(length = onlyLength())
            Word.WIDTH -> ending.copy(width = onlyLength())
            Word.STROKE -> ending.copy(stroke = stroke(Stroke()))
            else -> unexpected()
        }
    }
    return ending
}
