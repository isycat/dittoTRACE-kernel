package dittotrace.files

import dittotrace.drawing.Color
import dittotrace.drawing.DrawingSheet
import dittotrace.drawing.FrameItem
import dittotrace.drawing.FrameItemBase
import dittotrace.drawing.FramePoint
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.VerticalAlign
import dittotrace.geometry.Angle
import dittotrace.geometry.RealPoint
import dittotrace.model.Bytes
import dittotrace.model.withBracedOverbars
import dittotrace.syntax.SyntaxError
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.Token
import dittotrace.syntax.int
import dittotrace.syntax.list

private const val WRITTEN = 20231118
private const val BRACED_OVERBARS = 20210606

/** Reads a `.kicad_wks` file, or stops with a [SyntaxError]. */
fun readDrawingSheet(file: ByteArray): DrawingSheet = DrawingSheetReader(KicadReader(file, 0)).sheet()

/** The drawing sheet of a design that names no other. */
fun usualDrawingSheet(): DrawingSheet = readDrawingSheet(USUAL.encodeToByteArray())

/** The words that a line can end in after a point, for the corner it is measured from. */
private val CORNERS = mapOf(
    Word.LTCORNER to FramePoint.Corner.TOP_LEFT,
    Word.LBCORNER to FramePoint.Corner.BOTTOM_LEFT,
    Word.RBCORNER to FramePoint.Corner.BOTTOM_RIGHT,
    Word.RTCORNER to FramePoint.Corner.TOP_RIGHT,
)
private val PAGES = mapOf(Word.PAGE1ONLY to FrameItemBase.Pages.FIRST, Word.NOTONPAGE1 to FrameItemBase.Pages.OTHERS)

private class DrawingSheetReader(private val reader: KicadReader) {
    private var base = FrameItemBase()
    private var at = FramePoint()

    fun sheet(): DrawingSheet {
        val items = mutableListOf<FrameItem>()
        var setup = DrawingSheet.Setup()
        var generator = "pl_editor"
        if (reader.open() !in listOf(Word.KICAD_WKS, Word.DRAWING_SHEET)) reader.unexpected()
        reader.open(Word.VERSION)
        reader.version = reader.int().also { reader.close() }
        reader.lists {
            when (it) {
                Word.GENERATOR -> generator = reader.onlyText()
                Word.GENERATOR_VERSION -> {
                    reader.anyText()
                    reader.close()
                }
                Word.SETUP -> {
                    if (reader.version > WRITTEN) reader.fail("the file is of version ${reader.version}, newer than $WRITTEN")
                    setup = setup(setup)
                }
                Word.LINE, Word.RECT -> items += line(isRectangle = it == Word.RECT)
                Word.POLYGON -> items += polygons()
                Word.BITMAP -> items += picture()
                Word.TBTEXT -> items += text()
                else -> reader.unexpected()
            }
        }
        return DrawingSheet(items, setup, generator)
    }

    private fun setup(plain: DrawingSheet.Setup): DrawingSheet.Setup {
        var setup = plain
        reader.lists {
            setup = when (it) {
                Word.TEXTSIZE -> setup.copy(textSize = size())
                Word.LINEWIDTH -> setup.copy(lineWidth = number())
                Word.TEXTLINEWIDTH -> setup.copy(textThickness = number())
                Word.LEFT_MARGIN -> setup.copy(leftMargin = number())
                Word.RIGHT_MARGIN -> setup.copy(rightMargin = number())
                Word.TOP_MARGIN -> setup.copy(topMargin = number())
                Word.BOTTOM_MARGIN -> setup.copy(bottomMargin = number())
                else -> reader.unexpected()
            }
        }
        return setup
    }

    private fun number(): Double = reader.double().also { reader.close() }

    private fun size(): RealPoint = RealPoint(reader.double(), number())

    private fun anyText(): String = reader.anyText().also { reader.close() }

    private fun point(): FramePoint {
        var point = FramePoint(reader.double(), reader.double())
        while (reader.next() != Token.CLOSE) point = point.copy(corner = CORNERS[reader.word] ?: reader.unexpected())
        return point
    }

    /** Reads the lists of an item: those that all items have here, any other with [read]. */
    private inline fun parts(read: (Word) -> Unit) {
        base = FrameItemBase()
        at = FramePoint()
        reader.lists {
            when (it) {
                Word.NAME -> base = base.copy(name = anyText())
                Word.COMMENT -> base = base.copy(comment = anyText())
                Word.OPTION -> while (reader.next() != Token.CLOSE) base = base.copy(pages = PAGES[reader.word] ?: reader.unexpected())
                Word.REPEAT -> base = base.copy(count = reader.int().coerceIn(1, FrameItemBase.LARGEST_COUNT)).also { reader.close() }
                Word.INCRX -> base = base.copy(step = base.step.copy(x = number()))
                Word.INCRY -> base = base.copy(step = base.step.copy(y = number()))
                Word.POS, Word.START -> at = point()
                else -> read(it)
            }
        }
    }

    private fun line(isRectangle: Boolean): FrameItem {
        var end = FramePoint()
        var width = 0.0
        parts {
            when (it) {
                Word.END -> end = point()
                Word.LINEWIDTH -> width = number()
                else -> reader.unexpected()
            }
        }
        return if (isRectangle) FrameItem.Rectangle(base, at, end, width) else FrameItem.Line(base, at, end, width)
    }

    private fun polygons(): FrameItem {
        val outlines = mutableListOf<List<RealPoint>>()
        var rotation = Angle.ZERO
        var width = 0.0
        parts {
            when (it) {
                Word.PTS -> outlines.add(outline())
                Word.ROTATE -> rotation = Angle(number())
                Word.LINEWIDTH -> width = number()
                else -> reader.unexpected()
            }
        }
        return FrameItem.Polygons(base, at, outlines, rotation, width)
    }

    private fun outline(): List<RealPoint> = buildList {
        reader.lists { if (it == Word.XY) add(size()) else reader.unexpected() }
    }

    private fun picture(): FrameItem {
        var content = ByteArray(0)
        var scale = 1.0
        parts {
            when (it) {
                Word.SCALE -> scale = number()
                Word.LINEWIDTH -> number()
                Word.DATA -> content = reader.onlyBase64()
                Word.PNGDATA -> content = hexadecimalData()
                else -> reader.unexpected()
            }
        }
        return FrameItem.Picture(base, at, Bytes(content), scale)
    }

    private fun hexadecimalData(): ByteArray {
        val bytes = mutableListOf<Byte>()
        reader.lists {
            if (it != Word.DATA) reader.unexpected()
            for (digits in anyText().split(' ')) {
                if (digits.isNotEmpty()) {
                    bytes +=
                        (digits.toIntOrNull(HEXADECIMAL) ?: reader.fail("this is not the data of a picture")).toByte()
                }
            }
        }
        return bytes.toByteArray()
    }

    private fun text(): FrameItem {
        val words = withNamedVariables(reader.anyText())
        var text = FrameItem.Text(base, at, if (reader.version < BRACED_OVERBARS) withBracedOverbars(words) else words)
        parts {
            text = when (it) {
                Word.INCRLABEL -> text.copy(labelStep = reader.int()).also { reader.close() }
                Word.MAXLEN -> text.copy(most = text.most.copy(x = number()))
                Word.MAXHEIGHT -> text.copy(most = text.most.copy(y = number()))
                Word.ROTATE -> text.copy(rotation = Angle(number()))
                Word.FONT -> font(text.copy(color = Color.UNSPECIFIED))
                Word.JUSTIFY -> justified(text)
                else -> reader.unexpected()
            }
        }
        return text.copy(base = base, at = at)
    }

    private fun font(plain: FrameItem.Text): FrameItem.Text {
        var text = plain
        while (reader.next() != Token.CLOSE) {
            if (reader.token == Token.OPEN) reader.next()
            text = when (reader.word) {
                Word.FACE -> text.copy(face = reader.onlyText().ifEmpty { null })
                Word.BOLD -> text.copy(isBold = true)
                Word.ITALIC -> text.copy(isItalic = true)
                Word.SIZE -> text.copy(size = size())
                Word.COLOR -> text.copy(color = reader.onlyColor())
                Word.LINEWIDTH -> text.copy(thickness = number())
                else -> reader.unexpected()
            }
        }
        return text
    }

    private fun justified(plain: FrameItem.Text): FrameItem.Text {
        var text = plain
        while (reader.next() != Token.CLOSE) {
            text = when (reader.word) {
                Word.CENTER -> text.copy(horizontal = HorizontalAlign.CENTER, vertical = VerticalAlign.CENTER)
                Word.LEFT -> text.copy(horizontal = HorizontalAlign.LEFT)
                Word.RIGHT -> text.copy(horizontal = HorizontalAlign.RIGHT)
                Word.TOP -> text.copy(vertical = VerticalAlign.TOP)
                Word.BOTTOM -> text.copy(vertical = VerticalAlign.BOTTOM)
                else -> reader.unexpected()
            }
        }
        return text
    }

    private companion object {
        const val HEXADECIMAL = 16
    }
}

private val LETTERED = Regex("%(C.?|.?)", RegexOption.DOT_MATCHES_ALL)
private val VARIABLES = mapOf(
    "D" to "ISSUE_DATE",
    "R" to "REVISION",
    "K" to "KICAD_VERSION",
    "Z" to "PAPER",
    "S" to "#",
    "N" to "##",
    "F" to "FILENAME",
    "L" to "LAYER",
    "P" to "SHEETPATH",
    "Y" to "COMPANY",
    "T" to "TITLE",
) + ('0'..'8').associate { "C$it" to "COMMENT${it + 1}" }

/** The [text] with variables by name where older files have a letter after a `%`. */
private fun withNamedVariables(text: String): String = if ('%' in text) {
    LETTERED.replace(text) {
        val letters = it.groupValues[1]
        if (letters == "%") "%" else VARIABLES[letters]?.let { name -> "\${$name}" }.orEmpty()
    }
} else {
    text
}

/** Writes a `.kicad_wks` file. */
fun writeDrawingSheet(sheet: DrawingSheet): ByteArray = SyntaxWriter().run {
    list("kicad_wks") {
        list("version") { int(WRITTEN) }
        list("generator") { string(sheet.generator) }
        list("generator_version") { string("11.0") }
        setup(sheet.setup)
        for (item in sheet.items) item(item, sheet.setup)
    }
    finish()
}

private fun SyntaxWriter.setup(setup: DrawingSheet.Setup) = list("setup") {
    size("textsize", setup.textSize)
    number("linewidth", setup.lineWidth)
    number("textlinewidth", setup.textThickness)
    number("left_margin", setup.leftMargin)
    number("right_margin", setup.rightMargin)
    number("top_margin", setup.topMargin)
    number("bottom_margin", setup.bottomMargin)
}

private fun SyntaxWriter.number(name: String, value: Double) = list(name) { number(value) }

private fun SyntaxWriter.numberUnlessZero(name: String, value: Double) {
    if (value != 0.0) number(name, value)
}

private fun SyntaxWriter.size(name: String, value: RealPoint) = list(name) {
    number(value.x)
    number(value.y)
}

private fun SyntaxWriter.point(name: String, point: FramePoint) = list(name) {
    number(point.x)
    number(point.y)
    if (point.corner != FramePoint.Corner.BOTTOM_RIGHT) word(CORNERS.entries.first { it.value == point.corner }.key.spelling)
}

private fun SyntaxWriter.item(item: FrameItem, setup: DrawingSheet.Setup) {
    val base = item.base
    val word = when (item) {
        is FrameItem.Line -> Word.LINE
        is FrameItem.Rectangle -> Word.RECT
        is FrameItem.Polygons -> Word.POLYGON
        is FrameItem.Picture -> Word.BITMAP
        is FrameItem.Text -> Word.TBTEXT
    }
    list(word.spelling) {
        if (item is FrameItem.Text) string(item.text)
        text("name", base.name)
        when (item) {
            is FrameItem.Line -> ends(item, item.end, item.width, setup)
            is FrameItem.Rectangle -> ends(item, item.end, item.width, setup)
            is FrameItem.Polygons -> {
                point("pos", item.at)
                pages(base)
                repeats(item)
                numberUnlessZero("rotate", item.rotation.degrees)
                numberUnlessZero("linewidth", item.width)
            }
            is FrameItem.Picture -> {
                point("pos", item.at)
                pages(base)
                number("scale", item.scale)
                repeats(item)
            }
            is FrameItem.Text -> {
                point("pos", item.at)
                pages(base)
                look(item)
                repeats(item)
            }
        }
        if (base.comment.isNotEmpty()) text("comment", base.comment)
        if (item is FrameItem.Polygons) {
            for (outline in item.outlines) list("pts") { for (corner in outline) size("xy", corner) }
        }
        if (item is FrameItem.Picture) list("data") { quotedBase64(item.content.array) }
    }
}

private fun SyntaxWriter.ends(item: FrameItem, end: FramePoint, width: Double, setup: DrawingSheet.Setup) {
    point("start", item.at)
    point("end", end)
    pages(item.base)
    if (width != setup.lineWidth) numberUnlessZero("linewidth", width)
    repeats(item)
}

private fun SyntaxWriter.pages(base: FrameItemBase) {
    PAGES.entries.find { it.value == base.pages }?.let { list("option") { word(it.key.spelling) } }
}

private fun SyntaxWriter.repeats(item: FrameItem) {
    if (item.base.count <= 1) return
    list("repeat") { int(item.base.count) }
    numberUnlessZero("incrx", item.base.step.x)
    numberUnlessZero("incry", item.base.step.y)
    if (item is FrameItem.Text && item.labelStep != 1) list("incrlabel") { int(item.labelStep) }
}

private fun SyntaxWriter.look(item: FrameItem.Text) {
    numberUnlessZero("rotate", item.rotation.degrees)
    font(item)
    if (item.horizontal != HorizontalAlign.LEFT || item.vertical != VerticalAlign.CENTER) {
        list("justify") {
            if (item.horizontal != HorizontalAlign.LEFT) word(item.horizontal.name.lowercase())
            if (item.vertical != VerticalAlign.CENTER) word(item.vertical.name.lowercase())
        }
    }
    numberUnlessZero("maxlen", item.most.x)
    numberUnlessZero("maxheight", item.most.y)
}

private fun SyntaxWriter.font(item: FrameItem.Text) {
    val hasSize = item.size != RealPoint(0.0, 0.0)
    val hasColor = item.color != Color.UNSPECIFIED
    val hasStyle = item.isBold || item.isItalic || item.face != null
    val hasFont = hasSize || hasStyle || hasColor || item.thickness != 0.0
    if (hasFont) {
        list("font") {
            item.face?.let { text("face", it) }
            numberUnlessZero("linewidth", item.thickness)
            if (hasSize) size("size", item.size)
            if (item.isBold) word("bold")
            if (item.isItalic) word("italic")
            if (hasColor) color(item.color)
        }
    }
}

private const val USUAL = $$"""
(kicad_wks (version 20210606) (generator pl_editor)
(setup (textsize 1.5 1.5)(linewidth 0.15)(textlinewidth 0.15)
(left_margin 10)(right_margin 10)(top_margin 10)(bottom_margin 10))
(rect (name "") (start 110 34) (end 2 2) (comment "rect around the title block"))
(rect (name "") (start 0 0 ltcorner) (end 0 0) (repeat 2) (incrx 2) (incry 2))
(line (name "") (start 50 2 ltcorner) (end 50 0 ltcorner) (repeat 30) (incrx 50))
(tbtext "1" (name "") (pos 25 1 ltcorner) (font (size 1.3 1.3)) (repeat 100) (incrx 50))
(line (name "") (start 50 2 lbcorner) (end 50 0 lbcorner) (repeat 30) (incrx 50))
(tbtext "1" (name "") (pos 25 1 lbcorner) (font (size 1.3 1.3)) (repeat 100) (incrx 50))
(line (name "") (start 0 50 ltcorner) (end 2 50 ltcorner) (repeat 30) (incry 50))
(tbtext "A" (name "") (pos 1 25 ltcorner) (font (size 1.3 1.3)) (justify center) (repeat 100) (incry 50))
(line (name "") (start 0 50 rtcorner) (end 2 50 rtcorner) (repeat 30) (incry 50))
(tbtext "A" (name "") (pos 1 25 rtcorner) (font (size 1.3 1.3)) (justify center) (repeat 100) (incry 50))
(tbtext "Date: ${ISSUE_DATE}" (name "") (pos 87 6.9))
(line (name "") (start 110 5.5) (end 2 5.5))
(tbtext "${KICAD_VERSION}" (name "") (pos 109 4.1) (comment "Kicad version"))
(line (name "") (start 110 8.5) (end 2 8.5))
(tbtext "Rev: ${REVISION}" (name "") (pos 24 6.9) (font bold))
(tbtext "Size: ${PAPER}" (name "") (pos 109 6.9) (comment "Paper format name"))
(tbtext "Id: ${#}/${##}" (name "") (pos 24 4.1) (comment "Sheet id"))
(line (name "") (start 110 12.5) (end 2 12.5))
(tbtext "Title: ${TITLE}" (name "") (pos 109 10.7) (font (size 2 2) bold italic))
(tbtext "File: ${FILENAME}" (name "") (pos 109 14.3))
(line (name "") (start 110 18.5) (end 2 18.5))
(tbtext "Sheet: ${SHEETPATH}" (name "") (pos 109 17))
(tbtext "${COMPANY}" (name "") (pos 109 20) (font bold) (comment "Company name"))
(tbtext "${COMMENT1}" (name "") (pos 109 23) (comment "Comment 0"))
(tbtext "${COMMENT2}" (name "") (pos 109 26) (comment "Comment 1"))
(tbtext "${COMMENT3}" (name "") (pos 109 29) (comment "Comment 2"))
(tbtext "${COMMENT4}" (name "") (pos 109 32) (comment "Comment 3"))
(line (name "") (start 90 8.5) (end 90 5.5))
(line (name "") (start 26 8.5) (end 26 2))
)
"""
