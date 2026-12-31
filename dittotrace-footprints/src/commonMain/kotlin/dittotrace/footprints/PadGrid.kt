package dittotrace.footprints

import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.PlacedPad
import dittotrace.geometry.Point
import dittotrace.geometry.Transform
import dittotrace.maths.rounded
import dittotrace.model.Uuid
import kotlin.math.abs

/**
 * Pads of one size in even columns and rows, which can be changed as a whole. The two rows of an SOIC are one such grid of two columns,
 * and a QFP has two of them. Places can be empty.
 */
data class PadGrid(
    val columns: Int,
    val rows: Int,
    /** From one column to the next, and from one row to the next. 0 where there is one only. */
    val pitch: Point,
    val center: Point,
    /** How large the pads are as they lie, with their turn. */
    val size: Point,
    /** The pads by their places, which are counted from the top left. */
    val pads: Map<Place, Uuid>,
) {
    data class Place(val column: Int, val row: Int)

    /** From the outer edges on one side to those on the other. */
    val span: Point get() = Point((columns - 1) * pitch.x + size.x, (rows - 1) * pitch.y + size.y)

    /** Between the pads of one column and the next, and of one row and the next. */
    val gap: Point get() = Point(if (columns > 1) pitch.x - size.x else 0, if (rows > 1) pitch.y - size.y else 0)

    val isFull: Boolean get() = pads.size == columns * rows

    fun at(place: Place): Point = center + Point((2 * place.column - columns + 1) * pitch.x / 2, (2 * place.row - rows + 1) * pitch.y / 2)
}

/** The grids that the pads are in, those with the most pads first. Fields under a part, holes without copper and openings are in none. */
fun Footprint.padGrids(): List<PadGrid> = pads
    .filter { it.canHaveNumber && it.role != Pad.Role.HEAT_SINK && it.stack.main.offset == Point.ZERO }
    .groupBy { it.kind to it.sizeAsItLies() }
    // Pin 1 often has a shape of its own, so only the size counts.
    .flatMap { (key, alike) -> GridFinder(key.second).grids(alike) }
    .sortedByDescending { it.pads.size }

/** The size of the box around the pad. */
fun Pad.sizeAsItLies(): Point = PlacedPad(this, Transform()).box.run { Point(width.toInt(), height.toInt()) }

private class GridFinder(private val size: Point) {
    fun grids(pads: List<Pad>): List<PadGrid> {
        if (pads.isEmpty()) return emptyList()
        val grid = grid(pads)
        if (grid != null && pads.size >= grid.columns.toLong() * grid.rows * LEAST_FILLED) return listOf(grid)
        // Pads around all four sides that are as wide as long: those on the left and right are looked at on their own.
        val left = pads.minOf { it.at.x }
        val right = pads.maxOf { it.at.x }
        val (sides, others) = pads.partition { abs(it.at.x - left) <= CLOSE || abs(it.at.x - right) <= CLOSE }
        if (others.isEmpty()) return listOfNotNull(grid)
        return listOfNotNull(grid(sides)) + grids(others)
    }

    /** The one grid that all [pads] are in, or null where there is none or two pads are at one place. */
    private fun grid(pads: List<Pad>): PadGrid? {
        val x = Steps.of(pads.map { it.at.x }) ?: return null
        val y = Steps.of(pads.map { it.at.y }) ?: return null
        val places = pads.associate { PadGrid.Place(x.indexOf(it.at.x), y.indexOf(it.at.y)) to it.id }
        if (places.size < pads.size) return null
        return PadGrid(x.count, y.count, Point(x.pitch.rounded(), y.pitch.rounded()), Point(x.middle, y.middle), size, places)
    }

    private class Steps(private val first: Int, private val last: Int, val count: Int) {
        val pitch = if (count > 1) (last - first).toDouble() / (count - 1) else 0.0
        val middle = ((first.toLong() + last) / 2).toInt()

        fun indexOf(place: Int) = if (count > 1) ((place - first) / pitch).rounded() else 0

        fun holds(place: Int) = abs(first + indexOf(place) * pitch - place) <= CLOSE

        companion object {
            /** The steps that all [places] are on. Null where they are not even. */
            fun of(places: List<Int>): Steps? {
                val sorted = places.sorted()
                val gaps = sorted.zipWithNext { a, b -> b - a }.filter { it > CLOSE }
                val least = gaps.minOrNull() ?: return Steps(sorted.first(), sorted.last(), 1)
                val whole = sorted.last() - sorted.first()
                // Places between others can be left out all along the line, so that the step is a part of the least gap.
                return (1..PARTS).map { Steps(sorted.first(), sorted.last(), (whole.toDouble() * it / least).rounded() + 1) }
                    .find { steps -> steps.count <= MOST && places.all(steps::holds) }
            }

            private const val PARTS = 3
            private const val MOST = 1_000
        }
    }

    private companion object {
        /** Places as near as this are one: dimensions in inches are often rounded. */
        const val CLOSE = 6_000
        const val LEAST_FILLED = 0.3
    }
}
