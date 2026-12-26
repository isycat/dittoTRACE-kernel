package dittotrace.gerber

import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.arcIndex
import dittotrace.geometry.cos
import dittotrace.geometry.first
import dittotrace.geometry.isOnArc
import dittotrace.geometry.last
import dittotrace.geometry.sin
import dittotrace.maths.rounded
import dittotrace.syntax.ByteSink

internal fun ArcPlace.pointAt(angle: Angle): Point =
    Point((center.x + radius * angle.cos()).rounded(), (center.y + radius * angle.sin()).rounded())

/** Writes the commands of a Gerber file and knows which aperture and attributes are in force. */
internal class GerberPen(private val format: GerberFormat, private val origin: Point) {
    val body = ByteSink()
    val apertures = Apertures(format)
    private var aperture = 0
    private var attributes: List<Attribute> = emptyList()

    /** What a nanometre is in units of the file. */
    private val scale = powerOfTen(format.decimals) / NANOMETRES_OF_INCH * MILLIMETRES_OF_INCH

    fun line(text: String) {
        body.ascii(text)
        body.byte('\n'.code)
    }

    /** Writes how the attributes of [item] differ from those in force. */
    fun describe(item: ItemAttributes) {
        val wanted = if (format.hasNets) item.lines else emptyList()
        if (wanted == attributes) return
        val isAnyGone = attributes.any { old -> wanted.none { it.name == old.name } }
        if (isAnyGone) attribute("TD")
        for (new in wanted) if (isAnyGone || new !in attributes) attribute(new.command)
        attributes = wanted
    }

    fun attribute(command: String) = body.ascii(format.line(command))

    fun take(wanted: Aperture) {
        val number = apertures.number(wanted)
        if (number == aperture) return
        aperture = number
        line("D$number*")
    }

    fun moveTo(p: Point) = go(p, "D02*")

    fun lineTo(p: Point) = go(p, "D01*")

    fun flash(p: Point) = go(p, "D03*")

    private fun go(p: Point, command: String) {
        body.ascii("X${x(p).rounded()}Y${y(p).rounded()}")
        line(command)
    }

    private fun x(p: Point) = (p.x - origin.x).toDouble() * scale

    private fun y(p: Point) = -(p.y - origin.y).toDouble() * scale

    /** Goes to the start of an arc, with a line where that is the side of a region, and along it. */
    fun arc(place: ArcPlace, isInRegion: Boolean) {
        val start = place.pointAt(place.start)
        if (isInRegion) lineTo(start) else moveTo(start)
        val end = place.start + place.sweep
        turn(start, place.pointAt(end), place.center, isClockwise = place.start <= end)
    }

    fun arc(arc: Arc) {
        lineTo(arc.start)
        // The y of a file points up, so there it goes the other way round.
        turn(arc.start, arc.end, arc.center, isClockwise = !arc.isClockwise)
    }

    private fun turn(start: Point, end: Point, center: Point, isClockwise: Boolean) {
        line("G75*")
        line(if (isClockwise) "G02*" else "G03*")
        val reachX = (x(center) - x(start)).rounded()
        val reachY = (y(center) - y(start)).rounded()
        line("X${x(end).rounded()}Y${y(end).rounded()}I${reachX}J${reachY}D01*")
        line("G01*")
    }

    /** Fills what [draw] goes about. Regions have no aperture, so they say themselves what they are for. */
    inline fun region(item: ItemAttributes, draw: () -> Unit) {
        item.function?.let { attribute(it.attribute) }
        describe(item)
        line("G36*")
        draw()
        line("G37*")
        if (item.function != null) attribute("TD.AperFunction")
    }

    private companion object {
        const val NANOMETRES_OF_INCH = 25_400_000.0
        const val MILLIMETRES_OF_INCH = 25.4
        const val TEN = 10

        fun powerOfTen(exponent: Int): Double = (1..exponent).fold(1.0) { power, _ -> power * TEN }
    }
}

/** Takes a round pen of this [width]. */
internal fun GerberPen.take(width: Int, item: ItemAttributes) = take(Aperture(Aperture.Round(width, isPad = false), item.function))

/** Fills what is within [line]. */
internal fun GerberPen.region(line: Polyline, item: ItemAttributes) {
    if (line.size <= 2) return
    region(item) {
        moveTo(line.first())
        line("G01*")
        follow(line)
        if (line.first() != line.last()) lineTo(line.first())
    }
}

/** Goes on along [line] from its first point. */
internal fun GerberPen.follow(line: Polyline) {
    var i = 1
    while (i < line.size) {
        if (!line.isOnArc(i)) {
            lineTo(line[i++])
            continue
        }
        val number = line.arcIndex(i)
        arc(line.arcs[number])
        while (i < line.size && line.isOnArc(i) && line.arcIndex(i) == number) i++
    }
}
