package dittotrace.drawing

import dittotrace.geometry.Point

/** [text] with line ends put between words where a line would be wider than [width] less a pen of this [thickness]. */
fun Font.wrapped(text: String, width: Int, size: Point, thickness: Int, style: RunStyle): String {
    val space = layOut(TextRun(" "), Point.ZERO, size, style).x
    val lines = linesOf(text)
    return buildString {
        lines.forEachIndexed { i, line ->
            if (i > 0) append('\n')
            appendWrapped(words(line, size, style), width - thickness, space)
        }
    }
}

private class Word(val text: String, val width: Int)

private fun StringBuilder.appendWrapped(words: List<Word>, room: Int, space: Int) {
    var used = 0
    var spaces = 0
    var isStart = false
    for (word in words) {
        if (spaces > 0 && used + spaces * space + word.width > room) {
            append('\n')
            used = 0
            spaces = 0
            isStart = true
        }
        if (word.text == " ") {
            spaces++
            continue
        }
        if (!isStart) {
            repeat(spaces) { append(' ') }
            used += spaces * space
        }
        isStart = false
        append(word.text.removeSuffix(" "))
        spaces = if (word.text.endsWith(' ')) 1 else 0
        used += word.width
    }
}

/** The words of a [line], each with the space after it. Markup is not broken, nor are the words it touches parted from it. */
private fun Font.words(line: String, size: Point, style: RunStyle): List<Word> {
    val words = WordList(line, this, size)
    for (part in parseMarkup(line)) {
        when (part) {
            is Markup.Run -> words.add(part, style)
            is Markup.Group -> words.add(textOf(line, part), words.widthOf(part.parts, style.of(part.kind)))
        }
    }
    return words.found
}

private class WordList(private val line: String, private val font: Font, private val size: Point) {
    val found = mutableListOf<Word>()

    private fun widthOf(start: Int, end: Int, style: RunStyle) = font.layOut(TextRun(line, start, end), Point.ZERO, size, style).x

    fun widthOf(parts: List<Markup>, style: RunStyle): Int = parts.sumOf { part ->
        when (part) {
            is Markup.Run -> widthOf(part.start, part.end, style)
            is Markup.Group -> widthOf(part.parts, style.of(part.kind))
        }
    }

    /** Adds a word, or lengthens the last one where that has no space after it. */
    fun add(text: String, width: Int) {
        val last = found.lastOrNull()
        if (last == null || last.text.endsWith(' ')) {
            found += Word(text, width)
        } else {
            found[found.lastIndex] = Word(last.text + text, last.width + width)
        }
    }

    fun add(run: Markup.Run, style: RunStyle) {
        var start = run.start
        while (start < run.end) {
            val space = line.indexOf(' ', start)
            val end = if (space < 0 || space >= run.end) run.end else space + 1
            var inked = end
            while (inked > start && line[inked - 1].isWhitespace()) inked--
            add(line.substring(start, end), widthOf(start, if (inked == start) end else inked, style))
            start = end
        }
    }
}

private fun RunStyle.of(kind: Markup.Kind): RunStyle = when (kind) {
    Markup.Kind.SUBSCRIPT -> RunStyle(script = RunStyle.Script.SUBSCRIPT)
    Markup.Kind.SUPERSCRIPT -> RunStyle(script = RunStyle.Script.SUPERSCRIPT)
    Markup.Kind.OVERBAR -> this
}

private fun textOf(line: String, part: Markup): String = when (part) {
    is Markup.Run -> line.substring(part.start, part.end)
    is Markup.Group -> part.parts.joinToString("", "${part.kind.mark}{", "}") { textOf(line, it) }
}
