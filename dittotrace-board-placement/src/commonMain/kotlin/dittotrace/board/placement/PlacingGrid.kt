package dittotrace.board.placement

import dittotrace.geometry.AreaIndex
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Shape
import kotlin.math.min

/** The columns and rows of a grid between the sides of a box. They can go past the grid. */
internal class Cells(val columns: IntRange, val rows: IntRange)

/** One side of a board, looked at in points [step] apart: where there is room, and what it costs to be near what has its place. */
internal class PlacingGrid(private val box: Box, private val step: Int) {
    val origin = Point(box.left.floorDiv(step) * step, box.top.floorDiv(step) * step)
    private val width = (box.right - origin.x).floorDiv(step) + 2
    private val height = (box.bottom - origin.y).floorDiv(step) + 2
    private val free = BooleanArray(width * height)
    private val costs = IntArray(width * height)

    /** Frees the points that are on the board [outline] and at least half a step from its edge. */
    fun free(outline: AreaIndex) {
        forEachPoint(box) { cell, at -> free[cell] = outline.contains(at) }
        val reach = step / 2
        for (line in outline.area.polygons.flatMap { it.contours }) {
            for (i in 0..<line.segmentCount) {
                val side = line.segment(i)
                forEachPoint(Box.ofCorners(side.a, side.b).inflated(reach)) { cell, at ->
                    if (side.squaredDistanceTo(at) < reach.toLong() * reach) free[cell] = false
                }
            }
        }
    }

    fun copyFrom(other: PlacingGrid) {
        other.free.copyInto(free)
    }

    /** Takes the room in [box]. */
    fun take(box: Box) = forEachPoint(box) { cell, _ -> free[cell] = false }

    /** Takes the room on [shape] and up to [margin] around it. */
    fun take(shape: Shape, margin: Int) =
        forEachPoint(shape.box.inflated(margin)) { cell, at -> if (free[cell] && shape.collides(at, margin)) free[cell] = false }

    /** Makes places in [box] cost [COST], and those up to [margin] around it less the further off they are. */
    fun keepOff(box: Box, margin: Int) {
        val cells = cells(box.inflated(margin))
        val slope = maxOf(1, margin / step)
        fun part(i: Int, range: IntRange) = min(slope, min(i - range.first, range.last - i))
        forEachCell(cells) { cell, column, row ->
            val cost = COST * part(column, cells.columns) / slope * part(row, cells.rows) / slope
            costs[cell] = maxOf(costs[cell], cost)
        }
    }

    /** Whether all of [box] is on the grid and has room. */
    fun hasRoom(box: Box): Boolean {
        val cells = cells(box)
        return isOnGrid(cells) && cells.rows.all { row -> cells.columns.all { free[row * width + it] } }
    }

    private fun isOnGrid(cells: Cells) =
        minOf(cells.columns.first, cells.rows.first) >= 0 && cells.columns.last < width && cells.rows.last < height

    /** What the places in [box] cost together. */
    fun cost(box: Box): Int {
        var sum = 0
        forEachCell(cells(box)) { cell, _, _ -> sum += costs[cell] }
        return sum
    }

    private fun cells(box: Box) = Cells(cells(box.left - origin.x, box.right - origin.x), cells(box.top - origin.y, box.bottom - origin.y))

    private fun cells(from: Int, to: Int) = -(-from).floorDiv(step)..to.floorDiv(step)

    private inline fun forEachCell(cells: Cells, action: (cell: Int, column: Int, row: Int) -> Unit) {
        for (row in maxOf(cells.rows.first, 0)..minOf(cells.rows.last, height - 1)) {
            for (column in maxOf(cells.columns.first, 0)..minOf(cells.columns.last, width - 1)) action(row * width + column, column, row)
        }
    }

    private inline fun forEachPoint(box: Box, action: (cell: Int, at: Point) -> Unit) =
        forEachCell(cells(box)) { cell, column, row -> action(cell, Point(origin.x + column * step, origin.y + row * step)) }

    private companion object {
        /** What a place next to a footprint costs, in nanometres of connections. */
        const val COST = 500
    }
}
