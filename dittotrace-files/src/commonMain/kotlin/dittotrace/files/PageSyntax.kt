package dittotrace.files

import dittotrace.drawing.Paper
import dittotrace.drawing.TitleBlock
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.int
import dittotrace.syntax.list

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
