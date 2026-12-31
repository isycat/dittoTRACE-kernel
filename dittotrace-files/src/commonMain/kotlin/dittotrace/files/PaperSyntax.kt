package dittotrace.files

import dittotrace.drawing.Paper
import dittotrace.drawing.TitleBlock
import dittotrace.syntax.Token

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
