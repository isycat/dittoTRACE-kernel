package dittotrace.gerber

import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.first
import dittotrace.geometry.last
import dittotrace.syntax.ByteSink
import kotlin.math.abs

/** Where an arc is: about [center] from [start] on by [sweep]. Angles grow from x towards y, which points down. */
data class ArcPlace(val center: Point, val radius: Double, val start: Angle, val sweep: Angle)

/** Writes one Gerber file, object by object. Places are on the board, and the file counts them from [origin]. */
class GerberWriter(private val format: GerberFormat = GerberFormat(), origin: Point = Point.ZERO) {
    private val pen = GerberPen(format, origin)
    private val flashes = Flashes(format, pen)

    /** Says that what follows is drawn, or with false that it takes away from what is there. */
    fun polarity(isDark: Boolean) = pen.line(if (isDark) "%LPD*%" else "%LPC*%")

    /** Puts down [shape] with its middle at [at]. */
    fun flash(shape: FlashedShape, at: Point, item: ItemAttributes = ItemAttributes.NONE) = flashes.flash(shape, at, item)

    /** Straight lines that are one item, as those of a text. */
    fun strokes(segments: List<Segment>, width: Int, item: ItemAttributes = ItemAttributes.NONE) {
        pen.describe(item)
        pen.take(width, item)
        for (segment in segments) {
            pen.moveTo(segment.a)
            pen.lineTo(segment.b)
        }
    }

    fun arc(place: ArcPlace, width: Int, item: ItemAttributes = ItemAttributes.NONE) {
        pen.describe(item)
        pen.take(width, item)
        draw(place)
    }

    fun circle(center: Point, diameter: Int, width: Int, item: ItemAttributes = ItemAttributes.NONE) {
        pen.describe(item)
        pen.take(width, item)
        drawCircle(center, diameter / 2)
    }

    /** A filled circle. It is drawn and not flashed, so that it is not taken for a pad. */
    fun disc(center: Point, diameter: Int, item: ItemAttributes = ItemAttributes.NONE) {
        pen.describe(item)
        pen.take(diameter / 2, item)
        drawCircle(center, diameter / 2 / 2)
    }

    /** The [line] itself, and not what is in it. */
    fun outline(line: Polyline, width: Int, item: ItemAttributes = ItemAttributes.NONE) {
        if (line.size <= 1) return
        pen.describe(item)
        if (width == 0) return
        pen.take(width, item)
        pen.moveTo(line.first())
        pen.follow(line)
        if (line.isClosed && line.first() != line.last()) pen.lineTo(line.first())
    }

    /** What is within [line], which may not cross itself or have holes. */
    fun region(line: Polyline, item: ItemAttributes = ItemAttributes.NONE) = pen.region(line, item)

    private fun drawCircle(center: Point, radius: Int) {
        draw(ArcPlace(center, radius.toDouble(), Angle.ZERO, Angle.HALF))
        draw(ArcPlace(center, radius.toDouble(), Angle.HALF, Angle.HALF))
    }

    private fun draw(place: ArcPlace) {
        // Rounded to the digits of the file, the ends of a tiny arc can be one point, which would make it a full circle.
        val isTiny = abs(place.radius * place.sweep.radians) < LEAST_ARC || abs(place.sweep.degrees) < LEAST_SWEEP
        if (isTiny) drawInSteps(place) else pen.arc(place, isInRegion = false)
    }

    private fun drawInSteps(place: ArcPlace) {
        val end = place.start + place.sweep
        val from = minOf(place.start, end)
        val to = maxOf(place.start, end)
        pen.moveTo(place.pointAt(from))
        var angle = from + STEP
        while (angle < to) {
            pen.lineTo(place.pointAt(angle))
            angle += STEP
        }
        pen.lineTo(place.pointAt(to))
    }

    /** Ends what belongs together, so that nothing said of it goes on for what follows. */
    fun endGroup() = pen.describe(ItemAttributes.NONE)

    /** The whole file. [header] has the attributes of the file, and [remark] says what made it and when. */
    fun file(header: List<String>, remark: String): ByteArray {
        val file = ByteSink(HEADER_ROOM + pen.body.size)
        val lines = buildString {
            header.forEach { append(format.line(it)) }
            append("%FSLAX4${format.decimals}Y4${format.decimals}*%\n")
            append("G04 Gerber Fmt 4.${format.decimals}, Leading zero omitted, Abs format (unit mm)*\n")
            append("G04 ").append(remark).append("*\n%MOMM*%\n%LPD*%\nG01*\nG04 APERTURE LIST*\n")
            append(pen.apertures.definitions())
            append("G04 APERTURE END LIST*\n")
        }
        file.bytes(lines.encodeToByteArray())
        file.bytes(pen.body.toByteArray())
        file.ascii("M02*\n")
        return file.toByteArray()
    }

    private companion object {
        const val HEADER_ROOM = 1 shl 14
        const val LEAST_ARC = 100.0
        const val LEAST_SWEEP = 0.1
        val STEP = Angle(5.0)
    }
}

/** A straight line with round ends. One of no length is a dot. */
fun GerberWriter.segment(segment: Segment, width: Int, item: ItemAttributes = ItemAttributes.NONE) = strokes(listOf(segment), width, item)
