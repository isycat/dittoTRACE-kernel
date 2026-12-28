package dittotrace.footprints

import dittotrace.board.CURVE_ERROR
import dittotrace.board.Footprint
import dittotrace.board.PlacedPad
import dittotrace.drawing.Figure
import dittotrace.drawing.toPolyline
import dittotrace.geometry.Angle
import dittotrace.geometry.Disc
import dittotrace.geometry.Point
import dittotrace.geometry.Shape
import dittotrace.geometry.Transform
import dittotrace.geometry.collides
import dittotrace.geometry.rotated
import dittotrace.maths.rounded
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import kotlin.math.PI
import kotlin.math.ceil

/** Leaves of lines only the parts that keep [gap] to all [obstacles], and of these only those at least [shortest] long. */
internal class SilkCutter(private val obstacles: List<Shape>, private val gap: Int, private val shortest: Int) {
    /** A line that can be cut anywhere, from 0 at its start to its [length]. */
    private class Way(val length: Double, val at: (Double) -> Point, val part: (Double, Double) -> Figure)

    /** What is left of [figure], drawn with a pen [width] wide. It is the figure itself where all of it is. */
    fun cut(figure: Figure, width: Int): List<Figure> {
        val near = obstacles.filter { figure.isNear(it, width) }
        if (near.isEmpty()) return listOf(figure)
        val ways = ways(figure)
        val left = ways.map { way -> way to freeParts(way, near, width) }
        val isWhole = left.all { (way, parts) -> parts.singleOrNull()?.let { it.first <= 0.0 && it.second >= way.length } == true }
        if (isWhole) return listOf(figure)
        return left.flatMap { (way, parts) ->
            parts.filter { it.second - it.first >= shortest }.map { (from, to) -> way.part(from, to) }
        }
    }

    private fun Figure.isNear(obstacle: Shape, width: Int) = toPolyline(CURVE_ERROR).box.inflated(gap + width).intersects(obstacle.box)

    private fun freeParts(way: Way, near: List<Shape>, width: Int): List<Pair<Double, Double>> {
        fun isFree(place: Double): Boolean {
            val pen = Disc(way.at(place), width / 2)
            return near.none { it.collides(pen, gap) }
        }

        /** Where between [free] and [taken] the free part ends. */
        fun edge(free: Double, taken: Double): Double {
            var (a, b) = free to taken
            while (kotlin.math.abs(a - b) > ACCURACY) ((a + b) / 2).let { if (isFree(it)) a = it else b = it }
            return a
        }
        val steps = ceil(way.length / STEP).toInt().coerceAtLeast(1)
        val parts = ArrayList<Pair<Double, Double>>()
        var from: Double? = if (isFree(0.0)) 0.0 else null
        for (i in 1..steps) {
            val before = way.length * (i - 1) / steps
            val here = way.length * i / steps
            val start = from
            when {
                isFree(here) -> if (start == null) from = edge(here, before)
                start != null -> {
                    parts += start to edge(before, here)
                    from = null
                }
            }
        }
        from?.let { parts += it to way.length }
        return parts
    }

    private fun ways(figure: Figure): List<Way> = when (figure) {
        is Figure.Segment -> listOf(straight(figure.start, figure.end))
        is Figure.Arc -> listOf(round(figure))
        is Figure.Circle -> (0 until QUARTERS).map { quarter ->
            val start = figure.edge.rotated(figure.center, Angle.QUARTER * quarter.toDouble())
            round(Figure.Arc.turning(figure.center, start, Angle.QUARTER))
        }
        else -> figure.toPolyline(CURVE_ERROR).run { (0 until segmentCount).map { segment(it) } }.map { straight(it.a, it.b) }
    }

    private fun straight(start: Point, end: Point): Way {
        val whole = end - start
        val length = whole.length.toDouble()
        fun at(place: Double) = when {
            length == 0.0 || place <= 0.0 -> start
            place >= length -> end
            else -> start + Point((whole.x * (place / length)).rounded(), (whole.y * (place / length)).rounded())
        }
        return Way(length, ::at) { from, to -> Figure.Segment(at(from), at(to)) }
    }

    private fun round(arc: Figure.Arc): Way {
        val perUnit = Angle.HALF.degrees / (PI * arc.radius.coerceAtLeast(1))
        fun at(place: Double) = arc.start.rotated(arc.center, Angle(-perUnit * place))
        return Way(arc.sweep.degrees / perUnit, ::at) { from, to -> Figure.Arc.turning(arc.center, at(from), Angle(perUnit * (to - from))) }
    }

    private companion object {
        /** Lines are looked at every so often, which is less than any pad is wide with the gap around it. */
        const val STEP = 100_000.0
        const val ACCURACY = 500.0
        const val QUARTERS = 4
    }
}

/** What silk has to stay away from: the pads and the holes that are open on the front, or on the back. */
internal fun Footprint.openShapes(isOnBack: Boolean = false): List<Shape> {
    val mask = if (isOnBack) Layer.BACK_MASK else Layer.FRONT_MASK
    val copper = if (isOnBack) Layer.BACK_COPPER else Layer.FRONT_COPPER
    return pads.map { PlacedPad(it, Transform()) }.flatMap { pad ->
        listOfNotNull(
            pad.shape(copper).takeIf {
                mask in pad.pad.layers
            },
            pad.hole.takeIf { pad.pad.layers.intersects(LayerSet.ALL_COPPER) },
        )
    }
}
