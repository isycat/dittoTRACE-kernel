package dittotrace.board.view

import dittotrace.board.TableBody
import dittotrace.drawing.Stroke
import dittotrace.geometry.Box
import dittotrace.geometry.CompoundShape
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.Shape
import dittotrace.geometry.SimplePolygon
import dittotrace.geometry.ThickSegment

/** A table: its cells, row by row, and the lines between and about them. */
class TableForm(val body: TableBody, val cells: List<TextBoxForm>) : Form {
    class Line(val segment: Segment, val stroke: Stroke)

    val lines: List<Line> by lazy(LazyThreadSafetyMode.PUBLICATION) { columnLines() + rowLines() + outerLines() }

    private fun corners(row: Int, column: Int): List<Point> = cells[row * body.columnCount + column].corners

    override val box: Box = cells.fold(Box.EMPTY) { box, cell -> box.merged(cell.box) }
        .inflated(if (body.hasBorder) maxOf(0, body.border.width) / 2 else 0)

    override val missingFonts: Set<String> get() = cells.flatMapTo(HashSet()) { it.missingFonts }

    override val shape: Shape by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val area = SimplePolygon(Polyline(outerCorners(), closed = true))
        CompoundShape(listOf(area) + lines.map { ThickSegment(it.segment, maxOf(0, it.stroke.width)) })
    }

    /** Every cell to the middle of the lines about it. */
    override fun addTo(target: PolygonSet, clearance: Int, error: Int, side: ErrorSide) {
        val separators = if (body.hasColumnLines || body.hasRowLines) body.separators.width / 2 else 0
        val border = if (body.hasBorder || body.hasHeaderLine) body.border.width / 2 else 0
        cells.forEach { it.addTo(target, clearance + maxOf(0, separators, border), error, side) }
    }

    /** From the upper left corner of the text that is read, clockwise. */
    fun outerCorners(): List<Point> {
        val lastRow = body.rowCount - 1
        val lastColumn = body.columnCount - 1
        return listOf(
            corners(0, 0)[0],
            corners(0, lastColumn)[1],
            corners(lastRow, lastColumn)[LOWER_RIGHT],
            corners(lastRow, 0)[LOWER_LEFT],
        )
    }

    private fun columnLines(): List<Line> = buildList {
        for (column in 0 until body.columnCount - 1) {
            for (row in 0 until body.rowCount) {
                val stroke = stroke(row, body.hasColumnLines) ?: continue
                val span = body.cell(row, column).columnSpan
                if (span == 0 || column + span == body.columnCount) continue
                corners(row, column).let { add(Line(Segment(it[1], it[LOWER_RIGHT]), stroke)) }
            }
        }
    }

    private fun rowLines(): List<Line> = buildList {
        for (row in 0 until body.rowCount - 1) {
            val stroke = stroke(row, body.hasRowLines) ?: continue
            for (column in 0 until body.columnCount) {
                val span = body.cell(row, column).rowSpan
                if (span == 0 || row + span == body.rowCount) continue
                corners(row, column).let { add(Line(Segment(it[LOWER_RIGHT], it[LOWER_LEFT]), stroke)) }
            }
        }
    }

    private fun stroke(row: Int, hasLines: Boolean): Stroke? = when {
        row == 0 && body.hasHeaderLine -> body.border
        hasLines -> body.separators
        else -> null
    }

    private fun outerLines(): List<Line> {
        if (!body.hasBorder || body.border.width < 0) return emptyList()
        val corners = outerCorners()
        return corners.indices.map { Line(Segment(corners[it], corners[(it + 1) % corners.size]), body.border) }
    }

    private companion object {
        const val LOWER_RIGHT = 2
        const val LOWER_LEFT = 3
    }
}
