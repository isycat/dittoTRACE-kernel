package dittotrace.drawing.format

import dittotrace.drawing.LineStyle
import dittotrace.drawing.Margins
import dittotrace.yaml.LineValues
import dittotrace.yaml.ValueKind

/** The lines around a table or between its cells, of which two kinds can be missing. */
class TableLinesForm(first: String, second: String, usualStyle: LineStyle) : Words() {
    val hasNoFirst = flag(first)
    val hasNoSecond = flag(second)
    val stroke = StrokeWords(this, usualStyle)

    companion object {
        fun border(usualStyle: LineStyle) = TableLinesForm("no-outside", "no-header", usualStyle)

        fun separators(usualStyle: LineStyle) = TableLinesForm("no-rows", "no-columns", usualStyle)
    }
}

/** How far a text is in from the sides of its box: `margin` for all of them, or `margins` for left, top, right and bottom. */
class MarginWords(form: Words) {
    private val margin = form.length("margin")
    private val margins = form.word("margins", ValueKind.LENGTH and ValueKind.LENGTH and (ValueKind.LENGTH and ValueKind.LENGTH))

    fun set(values: LineValues, all: Margins) {
        if (all.top == all.left && all.right == all.left && all.bottom == all.left) {
            values[margin] = all.left
        } else {
            values[margins] = all.left to all.top to (all.right to all.bottom)
        }
    }

    fun get(values: LineValues): Margins {
        val (left, right) = values[margins] ?: return Margins(values[margin] ?: 0)
        return Margins(left.first, left.second, right.first, right.second)
    }
}
