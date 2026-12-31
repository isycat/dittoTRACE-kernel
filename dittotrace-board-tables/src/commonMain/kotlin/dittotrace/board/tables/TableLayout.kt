package dittotrace.board.tables

import dittotrace.board.BoardTable
import dittotrace.board.BoardTableCell
import dittotrace.board.BoardTextBox
import dittotrace.board.GeneratedTable
import dittotrace.board.TableBody
import dittotrace.board.view.BoardTexts
import dittotrace.board.view.TextForm
import dittotrace.board.withSizes
import dittotrace.drawing.Figure
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.Margins
import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.drawing.VerticalAlign
import dittotrace.geometry.Angle
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.maths.rounded
import dittotrace.model.Uuid
import kotlin.random.Random

/** Whether [table] says what [told] has, row by row. */
internal fun GeneratedTable.says(told: TableTexts): Boolean {
    val columns = shownColumns
    val rowCount = 1 + told.rows.size + if (told.last == null) 0 else 1
    if (body.columnCount != columns.size || body.rowCount != rowCount) return false
    if (told.rows.indices.any { rowKeys[it + 1] != told.rows[it].key }) return false
    return body.cells.map { it.box.content.text } == texts(told)
}

/** The texts of all cells, with those of the headings before them. */
private fun GeneratedTable.texts(told: TableTexts): List<String> {
    val columns = shownColumns
    val last = told.last?.let { listOf(it) + List(columns.size - 1) { "" } }.orEmpty()
    return columns.map { it.heading } + told.rows.flatMap { it.texts } + last
}

/**
 * Lays tables out anew. Each cell looks as the one did that said the same thing before, whichever row and column that was in, and
 * new ones look as those near them. Columns are as wide as their texts need or their settings say, and rows stay as high as they were.
 */
internal class TableLayout(private val texts: BoardTexts, private val random: Random) {
    /** The table [new] with what [told] has, with the cells of [old], the table as it was with its columns then. */
    fun of(new: GeneratedTable, old: GeneratedTable, told: TableTexts): GeneratedTable {
        val columns = new.shownColumns
        val rowCount = 1 + told.rows.size + if (told.last == null) 0 else 1
        val sources = Sources(old, columns.map { it.kind.word }, told)
        val written = new.texts(told)
        val style = Style(new)
        val cells = written.mapIndexed { i, text ->
            val row = i / columns.size
            val column = i % columns.size
            val own = sources.cell(row, column)
            val like = own ?: sources.like(row, column)?.renewed() ?: style.cell(row == 0)
            like.saying(text, columns[column].align)
        }
        val place = old.body.cells.firstOrNull()?.box?.outline ?: Figure.Rectangle(Point.ZERO, Point.ZERO)
        val sizes = Sizes(columns.size, rowCount, cells, new)
        val placed = listOf(cells.first().let { it.copy(box = it.box.copy(outline = place)) }) + cells.drop(1)
        val body = new.body.copy(List(columns.size) { 0 }, List(rowCount) { 0 }, placed)
        val sized = BoardTable(new.id, body, new.layer).withSizes(
            columns.indices.map { maxOf(sizes.width(it), columns[it].width) },
            sizes.heights((0 until rowCount).map { sources.height(it) }, 1..told.rows.size),
        )
        return new.copy(
            source = withMarks(new.source, columns.indexOfFirst { it.kind.word == "symbol" }, told),
            body = sized.body,
            rowKeys = told.rows.indices.associate { it + 1 to told.rows[it].key },
        )
    }

    private fun withMarks(source: GeneratedTable.Source, column: Int, told: TableTexts): GeneratedTable.Source {
        if (source !is GeneratedTable.Holes) return source
        val marks = told.rows.mapIndexedNotNull { i, row -> row.mark?.let { i + 1 to it } }.toMap()
        return source.copy(markColumn = column, marks = marks)
    }

    /** This cell for another place. */
    private fun BoardTableCell.renewed() = copy(box = box.copy(id = Uuid.random(random)), columnSpan = 1, rowSpan = 1)

    private fun BoardTableCell.saying(text: String, align: HorizontalAlign): BoardTableCell {
        val content = box.content.copy(text = text, format = box.content.format.copy(horizontal = align))
        return if (content == box.content) this else copy(box = box.copy(content = content, drawn = null))
    }

    /** How cells look that nothing before them was like. */
    private inner class Style(private val table: GeneratedTable) {
        private val first: TextFormat? = table.body.cells.firstOrNull()?.box?.content?.format
        private val angle = first?.angle ?: Angle.ZERO
        private val isMirrored = first?.isMirrored ?: table.layer.isBack

        fun cell(isHeading: Boolean): BoardTableCell {
            if (table.isPlain) return plain(TableText.HEIGHT)
            val isStack = table.source is GeneratedTable.Stack
            val size = if (isStack) STACK_TEXT else TEXT
            val pen = if (!isStack) {
                0
            } else if (isHeading) {
                STACK_HEADING_PEN
            } else {
                STACK_PEN
            }
            val format = TextFormat(Point(size, size), thickness = pen, angle = angle, isMirrored = isMirrored)
            val outline = Figure.Rectangle(Point.ZERO, Point.ZERO)
            return BoardTableCell(BoardTextBox(Uuid.random(random), StyledText("", format), outline, Margins(MARGIN), table.layer))
        }

        private fun plain(height: Int): BoardTableCell {
            val outline = Figure.Rectangle(Point.ZERO, Point.ZERO)
            val format = TextFormat(Point.ZERO, angle = angle, isMirrored = isMirrored)
            val box = BoardTextBox(Uuid.random(random), StyledText("", format), outline, Margins(0), table.layer)
            return BoardTableCell(box).withTextHeight(height)
        }
    }

    /** The sizes that [cells] of [columnCount] columns and [rowCount] rows need. */
    private inner class Sizes(
        private val columnCount: Int,
        rowCount: Int,
        private val cells: List<BoardTableCell>,
        private val table: GeneratedTable,
    ) {
        private val measures = List(rowCount * columnCount) { measure(it) }

        private fun row(row: Int) = measures.subList(row * columnCount, (row + 1) * columnCount)

        private fun measure(i: Int): Measure {
            val box = cells[i].box
            val shown = texts.shownInCell(box.content.text, table.layer, i / columnCount, i % columnCount)
            return Measure(box, shown)
        }

        fun width(column: Int): Int = (column until measures.size step columnCount).maxOf { measures[it].width }

        /** The heights of the rows, which had those of [held] before, or 0. The rows in [data] are alike where nothing else is known. */
        fun heights(held: List<Int>, data: IntRange): List<Int> {
            val needed = held.indices.map { i -> row(i).maxOf { if (i in data) maxOf(it.height, it.lineHeight) else it.height } }
            val common = held.slice(data).filter { it > 0 }.groupingBy { it }.eachCount()
                .maxWithOrNull(compareBy({ it.value }, { it.key }))?.key ?: needed.slice(data).maxOrNull() ?: 0
            return held.indices.map { i ->
                val height = if (i in data && held[i] == 0) common else held[i]
                if (height > 0 && height >= row(i).maxOf { it.least }) height else needed[i]
            }
        }
    }

    /** How large the text [shown] in [box] is, on one line if it says no other. */
    private inner class Measure(box: BoardTextBox, shown: String) {
        private val margins = box.margins
        private val format = box.content.format.copy(angle = Angle.ZERO, isMirrored = false)
        private val area = TextForm(shown, Point.ZERO, format, texts.fonts).glyphArea(ERROR, ErrorSide.INSIDE)
        private val glyphs = if (area.isEmpty()) null else area.box

        val width: Int = (glyphs?.width?.toInt() ?: 0) + ((margins.left + margins.right) * MARGIN_SHARE).toInt()
        val height: Int = (glyphs?.height?.toInt() ?: 0) + margins.top + margins.bottom

        /** The height by the lines of the font, whichever letters there are. */
        val lineHeight: Int = run {
            val line = (format.font(texts.fonts).interline(format.size.y.toDouble()) * format.lineSpacing).rounded()
            (shown.count { it == '\n' } + 1) * line + format.penWidth() + margins.top + margins.bottom
        }

        /** The height in which the text touches the sides. */
        val least: Int = glyphs?.let { box ->
            when (format.vertical) {
                VerticalAlign.TOP -> margins.top + box.bottom
                VerticalAlign.BOTTOM -> margins.bottom - box.top
                VerticalAlign.CENTER -> 2 * maxOf(-box.top, box.bottom)
            }
        } ?: 0
    }

    private companion object {
        const val TEXT = 1_270_000
        const val STACK_TEXT = 1_500_000
        const val STACK_PEN = 200_000
        const val STACK_HEADING_PEN = 300_000
        const val MARGIN = 1_002_500
        const val MARGIN_SHARE = 1.5
        const val ERROR = 20_000
    }
}

/** How the text of a table in plain words is written. */
internal object TableText {
    const val HEIGHT = 1_000_000
    const val PEN = 0.15
    const val ABOVE = 0.35
    const val BESIDE = 0.6
}

/** This cell with letters of that [height], and as much room about them as suits it. */
internal fun BoardTableCell.withTextHeight(height: Int): BoardTableCell {
    val format = box.content.format.copy(size = Point(height, height), thickness = (height * TableText.PEN).toInt())
    val beside = (height * TableText.BESIDE).toInt()
    val above = (height * TableText.ABOVE).toInt()
    return copy(box = box.copy(content = box.content.copy(format = format), margins = Margins(beside, above, beside, above), drawn = null))
}

/** Where the cells of [old] go in a table with the columns [words] and the rows that [told] has. */
private class Sources(private val old: GeneratedTable, private val words: List<String>, told: TableTexts) {
    private val body: TableBody = old.body
    private val columns: List<Int> = old.shownColumns.map { it.kind.word }.let { before ->
        words.map { word -> before.indexOf(word).takeIf { it in 0 until body.columnCount } ?: NONE }
    }
    private val rows: List<Int> = run {
        // A file of an older program does not say what its rows are about. They are taken as they come then.
        val byKey = old.rowKeys.entries.associate { (row, key) -> key to row }
        val oldRows = if (body.cells.isEmpty()) 0 else body.rowCount
        val lastRows = if ((old.source as? GeneratedTable.Holes)?.hasTotals == true) 1 else 0
        val data = if (byKey.isEmpty()) (1 until oldRows - lastRows).toList() else byKey.values.sorted()
        val middle = told.rows.indices.map { i -> (if (byKey.isEmpty()) data.getOrNull(i) else byKey[told.rows[i].key]) ?: NONE }
        val last = if (told.last == null) emptyList() else listOf((data.lastOrNull() ?: 0) + 1)
        (listOf(0) + middle + last).map { if (it in 0 until oldRows) it else NONE }
    }

    fun cell(row: Int, column: Int): BoardTableCell? =
        if (rows[row] == NONE || columns[column] == NONE) null else body.cell(rows[row], columns[column])

    fun height(row: Int): Int = if (rows[row] == NONE) 0 else body.rowHeights[rows[row]]

    /** The cell that a new one in this place takes its looks from: the nearest of the column, or else of the row. */
    fun like(row: Int, column: Int): BoardTableCell? {
        val inColumn = if (row == 0) null else nearest(row, 1 until rows.size) { cell(it, column) }
        return inColumn ?: nearest(column, words.indices) { cell(row, it) }
    }

    private fun nearest(from: Int, range: IntRange, cell: (Int) -> BoardTableCell?): BoardTableCell? =
        range.filter { it != from }.sortedBy { if (it < from) (from - it) * 2 - 1 else (it - from) * 2 }.firstNotNullOfOrNull(cell)

    private companion object {
        const val NONE = -1
    }
}
