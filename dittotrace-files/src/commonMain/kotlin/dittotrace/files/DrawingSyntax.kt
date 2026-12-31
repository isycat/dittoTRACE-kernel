package dittotrace.files

import dittotrace.drawing.Color
import dittotrace.drawing.Fill
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.LineEnding
import dittotrace.drawing.LineStyle
import dittotrace.drawing.Paper
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.drawing.TitleBlock
import dittotrace.drawing.VerticalAlign
import dittotrace.geometry.Point
import dittotrace.maths.rounded
import dittotrace.model.Uuid
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.Token

/** Reads a word that stands for one of [values]. */
fun <T> KicadReader.oneOf(values: Map<Word, T>): T {
    next()
    return word?.let { values[it] } ?: unexpected()
}

private val LINE_STYLES = mapOf(
    Word.DEFAULT to LineStyle.DEFAULT,
    Word.SOLID to LineStyle.SOLID,
    Word.DASH to LineStyle.DASH,
    Word.DOT to LineStyle.DOT,
    Word.DASH_DOT to LineStyle.DASH_DOT,
    Word.DASH_DOT_DOT to LineStyle.DASH_DOT_DOT,
)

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

fun SyntaxWriter.color(color: Color): Unit = list("color") {
    int((color.red * FULL).rounded())
    int((color.green * FULL).rounded())
    int((color.blue * FULL).rounded())
    number(color.alpha)
}

fun SyntaxWriter.stroke(stroke: Stroke, places: Int): Unit = list("stroke") {
    list("width") { units(stroke.width, places) }
    list("type") { word(stroke.style.name.lowercase()) }
    if (!stroke.color.isUnspecified) color(stroke.color)
}

private val FILLS = Fill.Kind.entries.associateBy { Word.valueOf(it.name) }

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

fun SyntaxWriter.fill(fill: Fill): Unit = list("fill") {
    list("type") { word(fill.kind.name.lowercase()) }
    if (fill.kind.hasColor) color(fill.color)
}

private val ENDINGS = LineEnding.Style.entries.associateBy { Word.valueOf(it.name) }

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

/** Writes [ending] as a list called [name], or nothing for one that is not drawn. */
fun SyntaxWriter.lineEnding(name: String, ending: LineEnding, places: Int) {
    if (ending.style == LineEnding.Style.NONE) return
    list(name) {
        word(ending.style.name.lowercase())
        if (ending.length > 0) list("length") { units(ending.length, places) }
        if (ending.width > 0) list("width") { units(ending.width, places) }
        if (ending.stroke.width > 0) stroke(ending.stroke.copy(color = Color.UNSPECIFIED), places)
    }
}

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

fun SyntaxWriter.effects(content: StyledText, places: Int): Unit = list("effects") {
    val format = content.format
    list("font") {
        format.face?.let { list("face") { string(it) } }
        list("size") {
            units(format.size.y, places)
            units(format.size.x, places)
        }
        if (format.lineSpacing != 1.0) list("line_spacing") { number(format.lineSpacing) }
        if (!format.hasAutomaticThickness) list("thickness") { units(format.thickness, places) }
        if (format.isBold) flag("bold", true)
        if (format.isItalic) flag("italic", true)
        if (!format.color.isUnspecified) color(format.color)
    }
    if (format.isMirrored || format.horizontal != HorizontalAlign.CENTER || format.vertical != VerticalAlign.CENTER) {
        list("justify") {
            if (format.horizontal != HorizontalAlign.CENTER) word(format.horizontal.name.lowercase())
            if (format.vertical != VerticalAlign.CENTER) word(format.vertical.name.lowercase())
            if (format.isMirrored) word("mirror")
        }
    }
    if (content.link.isNotEmpty()) list("href") { string(content.link) }
}

fun SyntaxWriter.flag(name: String, value: Boolean): Unit = list(name) { flag(value) }

fun SyntaxWriter.text(name: String, value: String): Unit = list(name) { string(value) }

fun SyntaxWriter.id(id: Uuid): Unit = text("uuid", id.toString())

/** Reads one of the notes users have made on an item into [properties]. */
fun KicadReader.property(properties: MutableMap<String, String>) {
    properties[text()] = text()
    close()
}

fun SyntaxWriter.properties(properties: Map<String, String>) {
    for (key in properties.keys.sorted()) {
        list("custom_property") {
            string(key)
            string(properties.getValue(key))
        }
    }
}

/** Reads the paper of a sheet, its own size between the two limits. */
fun KicadReader.paper(smallest: Double, largest: Double): Paper {
    val size = Paper.Size.of(text()) ?: fail("an unknown size of paper")
    if (size == Paper.Size.USER) {
        val paper = Paper.ofMillimetres(double().coerceIn(smallest, largest), double().coerceIn(smallest, largest))
        close()
        return paper
    }
    if (next() == Token.CLOSE) return Paper(size)
    if (word != Word.PORTRAIT) unexpected()
    close()
    return Paper(size, isPortrait = true)
}

fun SyntaxWriter.paper(paper: Paper): Unit = list("paper") {
    string(paper.size.label)
    if (paper.size == Paper.Size.USER) {
        number(paper.widthInMillimetres)
        number(paper.heightInMillimetres)
    } else if (paper.isPortrait) {
        word("portrait")
    }
}

fun KicadReader.titleBlock(): TitleBlock {
    var block = TitleBlock.NONE
    lists {
        block = when (it) {
            Word.TITLE -> block.copy(title = anyText())
            Word.DATE -> block.copy(date = anyText())
            Word.REV -> block.copy(revision = anyText())
            Word.COMPANY -> block.copy(company = anyText())
            Word.COMMENT -> {
                val number = int()
                if (number !in 1..TitleBlock.COMMENTS) fail("no comment has this number")
                block.withComment(number, anyText())
            }
            else -> unexpected()
        }
        close()
    }
    return block
}

fun SyntaxWriter.titleBlock(block: TitleBlock) {
    if (block.isEmpty) return
    list("title_block") {
        if (block.title.isNotEmpty()) text("title", block.title)
        if (block.date.isNotEmpty()) text("date", block.date)
        if (block.revision.isNotEmpty()) text("rev", block.revision)
        if (block.company.isNotEmpty()) text("company", block.company)
        for (number in 1..TitleBlock.COMMENTS) {
            val comment = block.comment(number)
            if (comment.isEmpty()) continue
            list("comment") {
                int(number)
                string(comment)
            }
        }
    }
}

private const val FULL = 255.0
