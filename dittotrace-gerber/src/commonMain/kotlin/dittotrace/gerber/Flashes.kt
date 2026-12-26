package dittotrace.gerber

import dittotrace.geometry.Angle
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.addRoundedRectangle
import dittotrace.geometry.cos
import dittotrace.geometry.normalized
import dittotrace.geometry.rotated
import dittotrace.geometry.sin
import dittotrace.geometry.toList
import dittotrace.maths.rounded

/** Puts down pads: with the plainest aperture there is for each, or as regions where the reader knows no macros. */
internal class Flashes(private val format: GerberFormat, private val pen: GerberPen) {
    fun flash(shape: FlashedShape, at: Point, item: ItemAttributes) = when (shape) {
        is FlashedShape.Circle -> put(Aperture.Round(shape.diameter, isPad = true), at, item)
        is FlashedShape.Oval -> oval(shape, at, item)
        is FlashedShape.Rectangle -> rectangle(shape, at, item)
        is FlashedShape.RoundedRectangle -> roundedRectangle(shape, at, item)
        is FlashedShape.ChamferedRectangle -> chamferedRectangle(shape, at, item)
        is FlashedShape.Trapezoid -> trapezoid(shape, at, item)
        is FlashedShape.Area -> area(shape.polygons, shape.angle, at, item)
        is FlashedShape.RegularPolygon ->
            put(Aperture.RegularPolygon(shape.diameter / 2 * 2, shape.corners, shape.angle.plain()), at, item)
    }

    private fun put(shape: Aperture.Shape, at: Point, item: ItemAttributes) {
        pen.take(Aperture(shape, item.function))
        pen.describe(item)
        pen.flash(at)
    }

    /** This without the sign of a zero. */
    private fun Angle.plain() = Angle(degrees + 0.0)

    private fun Point.turnedTo(angle: Angle) = if (angle.isCardinalVertical) Point(y, x) else this

    private fun oval(shape: FlashedShape.Oval, at: Point, item: ItemAttributes) {
        val angle = shape.angle.normalized()
        val size = shape.size
        when {
            angle.isCardinal -> put(Aperture.Oval(size.turnedTo(angle)), at, item)
            !format.hasMacros -> roundedRectangle(FlashedShape.RoundedRectangle(size, minOf(size.x, size.y) / 2, angle), at, item)
            size.x >= size.y -> put(Aperture.TurnedOval(size, angle.plain()), at, item)
            else -> {
                val turned = angle + Angle.QUARTER
                put(Aperture.TurnedOval(Point(size.y, size.x), if (turned > Angle.HALF) turned - Angle.HALF else turned), at, item)
            }
        }
    }

    private fun rectangle(shape: FlashedShape.Rectangle, at: Point, item: ItemAttributes) {
        val angle = shape.angle
        when {
            angle.isCardinal -> put(Aperture.Rectangle(shape.size.turnedTo(angle)), at, item)
            format.hasMacros -> put(Aperture.TurnedRectangle(shape.size, angle), at, item)
            else -> {
                val x = shape.size.x / 2
                val y = shape.size.y / 2
                trapezoid(FlashedShape.Trapezoid(listOf(Point(-x, y), Point(-x, -y), Point(x, -y), Point(x, y)), angle), at, item)
            }
        }
    }

    private fun roundedRectangle(shape: FlashedShape.RoundedRectangle, at: Point, item: ItemAttributes) {
        if (format.hasMacros) return put(Aperture.RoundedRectangle(shape.size, shape.radius, shape.angle.plain()), at, item)
        pen.region(item) { drawRounded(shape, at) }
    }

    /** Goes around the rectangle from its left side on, each side ending in the arc of its corner. */
    private fun drawRounded(shape: FlashedShape.RoundedRectangle, at: Point) {
        val radius = shape.radius
        val halfX = shape.size.x / 2
        val halfY = shape.size.y / 2
        val centers = listOf(Point(-1, -1), Point(1, -1), Point(1, 1), Point(-1, 1)).map {
            Point(it.x * (halfX - radius), it.y * (halfY - radius)).rotated(shape.angle) + at
        }
        val last = shape.angle - Angle.HALF
        pen.line("G01*")
        // The region ends where its last arc ends, so it has to start right there.
        pen.moveTo(centers.last() + Point((radius * last.cos()).rounded(), -(radius * last.sin()).rounded()))
        centers.forEachIndexed { i, center ->
            if (radius == 0) {
                pen.lineTo(center)
            } else {
                val start = shape.angle + Angle.HALF - Angle.QUARTER * i.toDouble()
                pen.arc(ArcPlace(center, radius.toDouble(), -start, Angle.QUARTER), isInRegion = true)
            }
        }
    }

    private fun trapezoid(shape: FlashedShape.Trapezoid, at: Point, item: ItemAttributes) {
        if (format.hasMacros) return put(Aperture.Polygon(shape.corners, shape.angle.plain(), isFree = false), at, item)
        pen.region(Polyline(shape.corners.map { it.rotated(shape.angle) + at }, closed = true), item)
    }

    private fun chamferedRectangle(shape: FlashedShape.ChamferedRectangle, at: Point, item: ItemAttributes) {
        val cut = shape.chamfered
        val isRounded = shape.radius != 0 && !(cut.topLeft && cut.topRight && cut.bottomRight && cut.bottomLeft)
        fun outline(at: Point, angle: Angle) = PolygonSet().also {
            it.addRoundedRectangle(
                at,
                shape.size,
                if (isRounded) shape.radius else 0,
                FINE_ERROR,
                ErrorSide.INSIDE,
                angle,
                shape.ratio,
                cut,
            )
        }
        if (isRounded || !format.hasMacros) return area(outline(at, shape.angle), shape.angle, at, item)
        val corners = outline(Point.ZERO, Angle.ZERO).polygons[0].outline.points.toList()
        put(Aperture.Polygon(corners, shape.angle.plain(), isFree = false), at, item)
    }

    private fun area(polygons: PolygonSet, angle: Angle, at: Point, item: ItemAttributes) {
        for (polygon in polygons.polygons) {
            val outline = polygon.outline
            if (!format.hasMacros || outline.size >= MOST_CORNERS) {
                pen.region(outline, item)
                continue
            }
            // Without its place and its turn, the shape is the same for all pads of a kind.
            val corners = outline.points.toList().map { (it - at).rotated(-angle) }
            put(Aperture.Polygon(corners + corners.first(), angle.plain(), isFree = true), at, item)
        }
    }

    private companion object {
        const val FINE_ERROR = 5_000

        /** Files may have macros of up to 5000 corners. */
        const val MOST_CORNERS = 4_990
    }
}
