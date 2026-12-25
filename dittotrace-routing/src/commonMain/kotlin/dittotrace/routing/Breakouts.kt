package dittotrace.routing

import dittotrace.geometry.Angle
import dittotrace.geometry.Disc
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Rectangle
import dittotrace.geometry.Segment
import dittotrace.geometry.SimplePolygon
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.crossings
import dittotrace.geometry.rotated
import kotlin.math.abs
import kotlin.math.sqrt

/** The ways out of [pad] that look good for a track of [width]. */
internal fun breakoutsOf(pad: Solid, width: Int): List<Polyline> = when (val shape = pad.shape(-1)) {
    is Rectangle -> outOf(shape, width)

    is ThickSegment -> {
        val half = Point(shape.width / 2, shape.width / 2)
        val a = shape.segment.a - half
        val b = shape.segment.b + half
        outOf(Rectangle(Point(minOf(a.x, b.x), minOf(a.y, b.y)), Point(abs(b.x - a.x), abs(b.y - a.y))), width)
    }

    is Disc -> List(EIGHTHS) {
        val reach = Point((shape.radius * sqrt(2.0)).toInt(), 0).rotated(Point.ZERO, Angle(-it * EIGHTH))
        polylineOf(shape.center, shape.center + reach)
    }

    is SimplePolygon -> {
        val reach = (maxOf(shape.box.width, shape.box.height) / 2).toInt() + PAST_EDGE
        (0 until EIGHTHS).mapNotNull {
            val end = (pad.at + Point(reach, 0)).rotated(pad.at, Angle(-it * EIGHTH))
            shape.outline.crossings(Segment(pad.at, end)).firstOrNull()?.let { edge -> polylineOf(pad.at, edge.at) }
        }
    }

    else -> emptyList()
}

/** Out of the middle, straight through each side and aslant through each corner. */
private fun outOf(pad: Rectangle, width: Int): List<Polyline> {
    val size = pad.size
    val center = pad.origin + Point(size.x / 2, size.y / 2)
    val across = Point(size.x / 2 + width, 0)
    val along = Point(0, size.y / 2 + width)
    val straight = listOf(across, -across, along, -along).map { polylineOf(center, center + it) }
    val shift = if (size.x > size.y) Point((size.x - size.y) / 2, 0) else Point(0, (size.y - size.x) / 2)
    val slant = width + minOf(size.x, size.y) / 2
    fun aslant(shift: Point, x: Int, y: Int) = polylineOf(center, center + shift, center + shift + Point(x * slant, y * slant))
    val slanted = if (size.x >= size.y) {
        listOf(aslant(shift, 1, 1), aslant(shift, 1, -1), aslant(-shift, -1, 1), aslant(-shift, -1, -1))
    } else {
        listOf(aslant(shift, 1, 1), aslant(-shift, 1, -1), aslant(shift, -1, 1), aslant(-shift, -1, -1))
    }
    return straight + slanted
}

private const val EIGHTHS = 8
private const val EIGHTH = 45.0
private const val PAST_EDGE = 5
