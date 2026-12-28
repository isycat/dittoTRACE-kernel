package dittotrace.footprints

import dittotrace.board.Footprint
import dittotrace.board.Pad
import dittotrace.board.PlacedPad
import dittotrace.drawing.Figure
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Shape
import dittotrace.geometry.SimplePolygon
import dittotrace.geometry.Transform
import dittotrace.geometry.collides
import dittotrace.maths.rounded
import dittotrace.model.compareNatural
import kotlin.math.sqrt

/** The names of pads that parts begin with. */
private val FIRST_NUMBERS = listOf("1", "A1", "K", "C")

/** The pad that the part begins with: `1`, `A1`, or the lowest number there is. */
val Footprint.firstPad: Pad? get() {
    val numbered = pads.filter { it.number.isNotEmpty() && it.canHaveNumber }
    val number = FIRST_NUMBERS.find { first -> numbered.any { it.number == first } }
        ?: numbered.map { it.number }.minWithOrNull(::compareNatural)
    return numbered.find { it.number == number }
}

/** A filled triangle that points at the first pad, where there is room beside it. */
internal class PinMark(private val footprint: Footprint, private val body: Box?, private val style: FootprintStyle) {
    private val isLarge = body != null && minOf(body.width, body.height) > LARGE_BODY
    private val width = if (isLarge) LARGE_WIDTH else SMALL_WIDTH
    private val length = if (isLarge) LARGE_LENGTH else SMALL_LENGTH
    private val pen = style.silkWidth
    private val off = style.silkGap + pen / 2

    fun figure(): Figure.Polygon? {
        val first = footprint.firstPad ?: return null
        val pad = PlacedPad(first, Transform()).box
        val obstacles = footprint.openShapes()
        val own = body?.inflated(style.silkOffset + pen)?.let { SimplePolygon(Polyline(corners(it), closed = true)) }
        val places = if (body != null && body.inflated(BARELY).run { contains(pad.left, pad.top) && contains(pad.right, pad.bottom) }) {
            emptyList()
        } else {
            places(pad)
        }
        return places.find { figure -> isFree(figure, obstacles + listOfNotNull(own)) } ?: atCorner(pad, obstacles)
    }

    private fun corners(box: Box) = listOf(box.origin, Point(box.right, box.top), box.end, Point(box.left, box.bottom))

    private fun isFree(figure: Figure.Polygon, obstacles: List<Shape>): Boolean {
        val mark = SimplePolygon(figure.line)
        return obstacles.none { it.collides(mark, pen) }
    }

    /** Beside the pad: along the row that it is in first, then on the side that is away from the part. */
    private fun places(pad: Box): List<Figure.Polygon> {
        val middle = pad.center
        val away = middle - (body?.center ?: footprint.padBox().center)
        val across = if (away.x > 0) Point(pad.right + off, middle.y) to Point(-1, 0) else Point(pad.left - off, middle.y) to Point(1, 0)
        val along = if (away.y > 0) Point(middle.x, pad.bottom + off) to Point(0, -1) else Point(middle.x, pad.top - off) to Point(0, 1)
        return listOf(along.copy(first = along.first.besideBody(pad)), across).map { (tip, way) -> triangle(tip.outwards(way), way) }
    }

    /** Moved off the side of the body as far as is needed, while the mark still points at the pad. */
    private fun Point.besideBody(pad: Box): Point {
        val taken = body?.inflated(style.silkOffset + 2 * pen) ?: return this
        val half = width / 2
        return when {
            y !in taken.top - length..taken.bottom + length -> this
            x < taken.center.x -> Point(minOf(x, taken.left - half).coerceAtLeast(pad.left), y)
            else -> Point(maxOf(x, taken.right + half).coerceAtMost(pad.right), y)
        }
    }

    private fun Point.outwards(way: Point): Point = Point(x.onGrid(-way.x), y.onGrid(-way.y))

    private fun Int.onGrid(way: Int): Int = when {
        way < 0 -> floorDiv(style.grid) * style.grid
        way > 0 -> -(-this).floorDiv(style.grid) * style.grid
        else -> (toDouble() / style.grid).rounded() * style.grid
    }

    private fun triangle(tip: Point, way: Point): Figure.Polygon {
        val back = tip - way * length
        val side = way.perpendicular * (width / 2)
        return Figure.Polygon(Polyline(listOf(tip, back + side, back - side), closed = true))
    }

    /** At the corner of the part next to the pad, pointing in. */
    private fun atCorner(pad: Box, obstacles: List<Shape>): Figure.Polygon? {
        val whole = (body?.inflated(style.silkOffset) ?: footprint.padBox()).let { box ->
            if (body == null) box else box.merged(footprint.padBox().inflated(style.silkGap))
        }
        val corner = corners(whole).minBy { (it - pad.center).squaredLength }
        val way = Point(if (corner.x > whole.center.x) -1 else 1, if (corner.y > whole.center.y) -1 else 1)
        val step = (pen / sqrt(2.0)).rounded()
        val tip = (corner - way * step).outwards(way)
        val line = listOf(tip, tip - Point(way.x * width, 0), tip - Point(0, way.y * width))
        val figure = Figure.Polygon(Polyline(line, closed = true))
        return figure.takeIf { isFree(it, obstacles) }
    }

    private companion object {
        const val LARGE_BODY = 3_000_000
        const val LARGE_WIDTH = 600_000
        const val LARGE_LENGTH = 420_000
        const val SMALL_WIDTH = 480_000
        const val SMALL_LENGTH = 330_000
        const val BARELY = 1_000
    }
}

internal fun Footprint.padBox(): Box = pads.fold(Box.EMPTY) { box, pad -> box.merged(PlacedPad(pad, Transform()).box) }
