package dittotrace.board.view

import dittotrace.board.Dimension
import dittotrace.drawing.FontSource
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.Circle
import dittotrace.geometry.CompoundShape
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Segment
import dittotrace.geometry.Shape
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.addCircle
import dittotrace.geometry.addOval
import dittotrace.geometry.rotated
import dittotrace.maths.rounded
import dittotrace.syntax.formatPlaces
import kotlin.math.abs
import kotlin.math.sign

/** The text and lines of a dimension. [unit] is that of dimensions that do not have one, and [read] fills in variables. */
class DimensionForm(val source: Dimension, private val unit: Dimension.Unit, private val fonts: FontSource, read: (String) -> String) :
    Form {
    private val start = source.start
    private val end = source.end
    private val lines = mutableListOf<Segment>()

    /** The circle about the text of a leader. */
    var ring: Circle? = null
        private set

    /** From one arrow to the other, for a dimension that has two. */
    var bar: Segment? = null
        private set

    /** Where the line of a radius turns to its text. */
    var knee: Point? = null
        private set

    /** What the dimension measures. */
    val measured: Int = when (val kind = source.kind) {
        is Dimension.Orthogonal -> abs(if (kind.isVertical) end.y - start.y else end.x - start.x)
        else -> (end - start).toReal().length.rounded()
    }

    /** What the dimension says, before variables are filled in. */
    val label: String = if (source.kind == Dimension.Center) source.value.override.orEmpty() else labelOf(source.value)

    private fun labelOf(style: Dimension.ValueStyle): String {
        val unit = unitOf(style)
        val suffix = when (style.unitStyle) {
            Dimension.UnitStyle.NONE -> ""
            Dimension.UnitStyle.BARE -> " ${unit.sign}"
            Dimension.UnitStyle.IN_BRACKETS -> " (${unit.sign})"
        }
        return style.prefix + (style.override ?: valueText()) + suffix + style.suffix
    }

    private val shownLabel = read(label)

    val text: TextForm = draw()

    /** The straight lines of the dimension, with its arrows. */
    val segments: List<Segment> get() = lines

    /** The measured value as a number. */
    fun valueText(): String {
        val style = source.value
        val unit = unitOf(style)
        val places = when {
            !style.precision.dependsOnUnit -> style.precision.places
            unit == Dimension.Unit.MIL -> maxOf(0, style.precision.places - 3)
            unit == Dimension.Unit.MILLIMETRE -> style.precision.places - 1
            else -> style.precision.places
        }
        val text = formatPlaces(measured / unit.length, places)
        return if (style.dropsZeros && places > 0) text.trimEnd('0').removeSuffix(".") else text
    }

    private fun unitOf(style: Dimension.ValueStyle) = if (style.unit == Dimension.Unit.AUTOMATIC) unit else style.unit

    private val width = source.lines.width

    override val box: Box by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val own = if (source.kind == Dimension.Center) Box(start.x, start.y, start.x, start.y) else text.lineBox
        val whole = (lines.map { Box.ofCorners(it.a, it.b) } + listOfNotNull(ring?.let(::boxOf)))
            .fold(own) { box, line -> box.merged(line.inflated(width / 2)) }
        Box(whole.left, whole.top, whole.right + 1, whole.bottom + 1)
    }

    private fun boxOf(circle: Circle) = Box.ofCorners(circle.center, circle.center).inflated(circle.radius)

    override val shape: Shape by lazy(LazyThreadSafetyMode.PUBLICATION) {
        CompoundShape(text.glyphs.parts + lineShapes())
    }

    /** The lines as wide as they are drawn. */
    fun lineShapes(): List<Shape> {
        val ring = ring?.let { ring ->
            val outline = PolygonSet().also { it.addCircle(ring.center, ring.radius, FINE_ERROR, ErrorSide.INSIDE) }.outline(0)
            (0 until outline.segmentCount).map { ThickSegment(outline.segment(it), width) }
        }
        return lines.map { ThickSegment(it, width) } + ring.orEmpty()
    }

    /** The lines without the text. */
    override fun addTo(target: PolygonSet, clearance: Int, error: Int, side: ErrorSide) {
        lines.forEach { target.addOval(it.a, it.b, width + 2 * clearance, error, side) }
        ring?.let { target.addCircle(it.center, it.radius + width / 2 + clearance, error, side) }
    }

    fun covers(p: Point, accuracy: Int): Boolean = text.covers(p) || lineShapes().any { it.collides(p, accuracy) }

    private fun draw(): TextForm = when (val kind = source.kind) {
        is Dimension.Aligned -> drawAligned(kind)
        is Dimension.Orthogonal -> drawOrthogonal(kind)
        is Dimension.Leader -> drawLeader(kind)
        is Dimension.Radial -> drawRadial(kind)
        Dimension.Center -> {
            drawCross(end - start)
            textAt(start)
        }
    }

    private fun drawAligned(kind: Dimension.Aligned): TextForm {
        val along = end - start
        val across = if (kind.height > 0) Point(-along.y, along.x) else Point(along.y, -along.x)
        val reach = abs(kind.height) - source.lines.extensionOffset + kind.extensionHeight
        for (from in listOf(start, end)) line(from + across.resized(source.lines.extensionOffset), across.resized(reach))
        val offset = across.resized(abs(kind.height))
        return drawBar(kind, start + offset, end + offset, Angle.of(along), textRoom = -1)
    }

    private fun drawOrthogonal(kind: Dimension.Orthogonal): TextForm {
        val across = if (kind.isVertical) Point(kind.height, 0) else Point(0, kind.height)
        val reach = abs(kind.height) - source.lines.extensionOffset + kind.extensionHeight
        line(start + across.resized(source.lines.extensionOffset), across.resized(reach))
        val from = start + across.resized(abs(kind.height))
        val to = if (kind.isVertical) Point(from.x, end.y) else Point(end.x, from.y)
        val other = if (kind.isVertical) Point(end.x - to.x, 0) else Point(0, end.y - to.y)
        val otherReach = (other.toReal().length - source.lines.extensionOffset + kind.extensionHeight).toInt()
        line(to - other.resized(kind.extensionHeight), other.resized(otherReach))
        return drawBar(kind, from, to, Angle.of(to - from), textRoom = 1)
    }

    /** Draws the line between the arrows and the text beside or in it. */
    private fun drawBar(kind: Dimension.Straight, from: Point, to: Point, direction: Angle, textRoom: Int): TextForm {
        val format = source.text.content.format
        val middle = (to - from) / 2
        bar = Segment(from, to)
        val at = when (source.lines.textPlace) {
            Dimension.TextPlace.OUTSIDE -> from + middle + above(middle).resized(format.penWidth() + format.size.y)
            Dimension.TextPlace.IN_LINE -> from + middle
            Dimension.TextPlace.FREE -> source.text.at
        }
        val text = textAt(at, if (source.lines.keepsTextAligned) readable(middle) else format.angle)
        lines += outside(room(text, textRoom), Segment(from, to))
        if (kind.arrowsPointOut) {
            arrow(from, direction)
            arrow(to, direction + Angle.HALF)
        } else {
            arrow(from, direction + Angle.HALF, source.lines.arrowLength * TAIL)
            arrow(to, direction, source.lines.arrowLength * TAIL)
        }
        return text
    }

    /** From a line that goes [along], the way to its upper side, or to the left of one that is upright. */
    private fun above(along: Point): Point = along.rotated(
        when {
            along.x == 0 -> Angle.QUARTER * -along.y.sign.toDouble()
            along.x < 0 -> -Angle.QUARTER
            else -> Angle.QUARTER
        },
    )

    private fun drawLeader(kind: Dimension.Leader): TextForm {
        val text = textAt(source.text.at)
        val box = roomBox(text, 2)
        val room = room(text, 2)
        val first = end - start
        val from = start + first.resized(source.lines.extensionOffset)
        val circle = if (kind.frame == Dimension.Leader.Frame.CIRCLE) {
            Circle(box.center, (box.width / 2.0 - text.format.penWidth() / 2.0).toInt())
        } else {
            null
        }
        fun meet(line: Segment) = if (circle != null) firstCrossing(circle, line) else firstCrossing(room, line)
        val stop = meet(Segment(start, end)) ?: end
        lines += Segment(from, stop)
        arrow(from, Angle.of(first))
        if (shownLabel.isNotEmpty()) {
            if (kind.frame ==
                Dimension.Leader.Frame.RECTANGLE
            ) {
                room.outline(0).let { o -> repeat(o.segmentCount) { lines += o.segment(it) } }
            }
            ring = circle
        }
        if (stop == end) meet(Segment(end, text.at))?.let { lines += Segment(end, it) }
        return text
    }

    private fun drawRadial(kind: Dimension.Radial): TextForm {
        drawCross(Point(0, source.lines.arrowLength))
        val radial = (end - start).resized(kind.leaderLength)
        val knee = end + radial
        this.knee = knee
        val at = source.text.at
        val angle = if (source.lines.keepsTextAligned) Angle(readable(at - knee).degrees.rounded().toDouble()) else null
        val text = textAt(at, angle ?: source.text.content.format.angle)
        val room = room(text, 1)
        lines += outside(room, Segment(end, knee))
        lines += outside(room, Segment(knee, at))
        arrow(end, Angle.of(radial))
        return text
    }

    private fun drawCross(arm: Point) {
        lines += Segment(start - arm, start + arm)
        arm.rotated(-Angle.QUARTER).let { lines += Segment(start - it, start + it) }
    }

    private fun textAt(at: Point, angle: Angle = source.text.content.format.angle): TextForm {
        val format = source.text.content.format.copy(angle = angle.normalized())
        val drawn = source.text.drawn?.takeIf { at == source.text.at }
        return TextForm(shownLabel, at, format, fonts, drawn, source.text.isKnockout)
    }

    /** The angle of a text along [line] that is not upside down. */
    private fun readable(line: Point): Angle {
        val angle = (Angle.FULL - Angle.of(line)).normalized()
        return if (angle > Angle.QUARTER && angle <= Angle.THREE_QUARTER) angle - Angle.HALF else angle
    }

    private fun roomBox(text: TextForm, pens: Int): Box = text.lineBox.inflated(text.format.size.x / 2, pens * text.format.penWidth())

    /** The place about [text] that lines keep out of, [pens] times the width of its pen above and below it. */
    private fun room(text: TextForm, pens: Int): PolygonSet {
        val box = roomBox(text, pens)
        return PolygonSet(box).rotated(text.format.angle, box.center)
    }

    private fun line(from: Point, by: Point) {
        lines += Segment(from, from + by)
    }

    private fun arrow(at: Point, direction: Angle, tail: Int = 0) {
        if (tail != 0) line(at, Point(tail, 0).rotated(-direction))
        val side = Point(source.lines.arrowLength, 0)
        line(at, side.rotated(-direction + ARROW_ANGLE))
        line(at, side.rotated(-direction - ARROW_ANGLE))
    }

    private companion object {
        const val TAIL = 2
        val ARROW_ANGLE = Angle(27.5)

        val Dimension.Unit.sign: String get() = when (this) {
            Dimension.Unit.INCH -> "in"
            Dimension.Unit.MIL -> "mils"
            else -> "mm"
        }

        val Dimension.Unit.length: Double get() = when (this) {
            Dimension.Unit.INCH -> 25_400_000.0
            Dimension.Unit.MIL -> 25_400.0
            else -> 1_000_000.0
        }

        /** Where a line from its first end into [area] meets the edge; null where it starts inside or does not meet it. */
        fun firstCrossing(area: PolygonSet, line: Segment): Point? {
            if (area.contains(line.a)) return null
            var nearest = line.b
            val outline = area.outline(0)
            for (i in 0 until outline.segmentCount) {
                val p = outline.segment(i).crossing(line) ?: continue
                if (line.a.squaredDistanceTo(p) < line.a.squaredDistanceTo(nearest)) nearest = p
            }
            return nearest.takeIf { it != line.a }
        }

        fun firstCrossing(circle: Circle, line: Segment): Point? {
            if (circle.contains(line.a)) return null
            var nearest = line.b
            for (p in circle.crossings(line).toList()) {
                if (line.a.squaredDistanceTo(p) < line.a.squaredDistanceTo(nearest)) nearest = p
            }
            return nearest.takeIf { it != line.a }
        }

        /** The parts of [line] outside [area]. */
        fun outside(area: PolygonSet, line: Segment): List<Segment> {
            val fromA = firstCrossing(area, line)
            val fromB = firstCrossing(area, Segment(line.b, line.a))
            val isWhole = fromA != null && fromB != null &&
                ((fromB == line.a && fromA == line.b) || (fromA == fromB && line.a == line.b))
            val parts = listOfNotNull(fromA?.let { Segment(line.a, it) }, fromB?.takeIf { !isWhole }?.let { Segment(it, line.b) })
            val isClear = parts.isEmpty() && !area.contains(line.a) && !area.contains(line.b)
            return if (isClear) listOf(line) else parts
        }
    }
}
