package dittotrace.files

import dittotrace.drawing.Color
import dittotrace.drawing.Fill
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.LineEnding
import dittotrace.drawing.LineStyle
import dittotrace.drawing.Paper
import dittotrace.drawing.Stroke
import dittotrace.drawing.StyledText
import dittotrace.drawing.TitleBlock
import dittotrace.drawing.VerticalAlign
import dittotrace.model.Uuid
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.flag
import dittotrace.syntax.int
import dittotrace.syntax.list

/** Reads a word that stands for one of [values]. */
fun <T> KicadReader.oneOf(values: Map<Word, T>): T {
    next()
    return word?.let { values[it] } ?: unexpected()
}

fun SyntaxWriter.stroke(stroke: Stroke, places: Int): Unit = list("stroke") {
    list("width") { units(stroke.width, places) }
    list("type") { word(stroke.style.name.lowercase()) }
    if (!stroke.color.isUnspecified) color(stroke.color)
}

fun SyntaxWriter.fill(fill: Fill): Unit = list("fill") {
    list("type") { word(fill.kind.name.lowercase()) }
    if (fill.kind.hasColor) color(fill.color)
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

fun SyntaxWriter.paper(paper: Paper): Unit = list("paper") {
    string(paper.size.label)
    if (paper.size == Paper.Size.USER) {
        number(paper.widthInMillimetres)
        number(paper.heightInMillimetres)
    } else if (paper.isPortrait) {
        word("portrait")
    }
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
