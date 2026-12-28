package dittotrace.drawing.format

import dittotrace.drawing.Paper
import dittotrace.drawing.TitleBlock
import dittotrace.yaml.YamlNode
import dittotrace.yaml.YamlWriter
import kotlin.math.round

private const val PORTRAIT = "portrait"
private const val SIZE = "size"
private const val PARTS_OF_MILLIMETRE = 1e6

/** `A3 portrait`, or `size 100 80` for paper of a size of its own. Where nothing is said it is A4. */
fun YamlWriter.paper(paper: Paper) {
    if (paper == Paper(Paper.Size.A4)) return
    line("paper") {
        if (paper.size == Paper.Size.USER) {
            word(SIZE).number(rounded(paper.widthInMillimetres)).number(rounded(paper.heightInMillimetres))
        } else {
            word(paper.size.label)
            if (paper.isPortrait) word(PORTRAIT)
        }
    }
}

private fun rounded(length: Double) = round(length * PARTS_OF_MILLIMETRE) / PARTS_OF_MILLIMETRE

fun YamlNode.paper(): Paper = only {
    if (skip(SIZE)) {
        Paper.ofMillimetres(number(), number())
    } else {
        val word = word()
        Paper(Paper.Size.of(word) ?: fail("'$word' is no size of paper"), isPortrait = skip(PORTRAIT))
    }
}

/** Writes what the title block of a sheet says. */
fun YamlWriter.titleBlock(block: TitleBlock) = section("title block") {
    fun said(key: String, value: String) = if (value.isEmpty()) Unit else text(key, value)
    said("title", block.title)
    said("date", block.date)
    said("revision", block.revision)
    said("company", block.company)
    section("comments") { for (number in 1..TitleBlock.COMMENTS) said(number.toString(), block.comment(number)) }
}

fun YamlNode.titleBlock(): TitleBlock {
    val entries = Entries(this)
    var block = TitleBlock(entries.text("title"), entries.text("date"), entries.text("revision"), entries.text("company"))
    entries.take("comments")?.entries { key, node ->
        val number = key.toIntOrNull()?.takeIf { it in 1..TitleBlock.COMMENTS } ?: node.unknown(key)
        block = block.withComment(number, node.text())
    }
    entries.finish()
    return block
}
