package dittotrace.schematic.files

import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.Graphic
import dittotrace.drawing.LineEnding
import dittotrace.drawing.LineStyle
import dittotrace.drawing.Stroke
import dittotrace.files.KicadReader
import dittotrace.files.Word
import dittotrace.files.angle
import dittotrace.files.fill
import dittotrace.files.flag
import dittotrace.files.id
import dittotrace.files.lineEnding
import dittotrace.files.lists
import dittotrace.files.onlyAngle
import dittotrace.files.onlyFlag
import dittotrace.files.onlyId
import dittotrace.files.onlyLength
import dittotrace.files.onlyPoint
import dittotrace.files.properties
import dittotrace.files.property
import dittotrace.files.restOfLists
import dittotrace.files.stroke
import dittotrace.files.unexpected
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.PointList
import dittotrace.geometry.Polyline
import dittotrace.geometry.arcCenter
import dittotrace.geometry.first
import dittotrace.geometry.last
import dittotrace.geometry.removeLast
import dittotrace.geometry.rounded
import dittotrace.geometry.toList
import dittotrace.geometry.toReal
import dittotrace.model.Uuid
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.Token
import dittotrace.syntax.list

/** The width of lines where a file does not say. */
internal val PLAIN_STROKE = Stroke(width = 6 * MIL)

internal val SHAPE_WORDS = setOf(
    Word.ARC,
    Word.BEZIER,
    Word.CIRCLE,
    Word.ELLIPSE,
    Word.ELLIPSE_ARC,
    Word.POLYLINE,
    Word.RECTANGLE,
)

/** What a list says of a shape. Those of a library [isUpsideDown]: up is towards higher numbers. */
internal class ShapeReader(private val reader: KicadReader, private val word: Word, private val isUpsideDown: Boolean) {
    private val points = PointList()
    private var start = if (word == Word.ARC) Point(1, 0) else Point.ZERO
    private var mid: Point? = null
    private var end = if (word == Word.ARC) Point(0, 1) else Point.ZERO
    private var center = Point.ZERO
    private var radius = if (isUpsideDown) 1 else 0
    private var majorRadius = 1
    private var minorRadius = 1
    private var rotation = Angle.ZERO
    private var startAngle = Angle.ZERO
    private var endAngle = Angle.QUARTER
    private var stroke = PLAIN_STROKE
    private var fill = Fill.NONE
    private var startEnding = LineEnding.NONE
    private var endEnding = LineEnding.NONE

    var isPrivate: Boolean = false
        private set
    var id: Uuid? = null
        private set
    var isLocked: Boolean = false
        private set
    val properties: MutableMap<String, String> = mutableMapOf()

    val graphic: Graphic get() = Graphic(figure(), stroke, fill, startEnding, endEnding)

    fun read(): ShapeReader {
        reader.next()
        isPrivate = reader.word == Word.PRIVATE
        if (isPrivate) reader.next()
        reader.restOfLists(::part)
        return this
    }

    private fun part(part: Word) {
        when (part) {
            Word.START -> start = point()
            Word.MID -> mid = point()
            Word.END -> end = point()
            Word.CENTER -> center = point()
            Word.RADIUS -> if (word == Word.ARC) oldArc() else radius = reader.onlyLength()
            Word.MAJOR_RADIUS -> majorRadius = reader.onlyLength()
            Word.MINOR_RADIUS -> minorRadius = reader.onlyLength()
            Word.ROTATION_ANGLE -> rotation = reader.onlyAngle()
            Word.START_ANGLE -> startAngle = reader.onlyAngle()
            Word.END_ANGLE -> endAngle = reader.onlyAngle()
            Word.PTS -> reader.lists {
                if (it != Word.XY) reader.unexpected()
                points.add(point())
            }
            Word.STROKE -> stroke = reader.stroke(PLAIN_STROKE)
            Word.FILL -> fill = reader.fill()
            Word.START_SHAPE -> startEnding = reader.lineEnding()
            Word.END_SHAPE -> endEnding = reader.lineEnding()
            Word.UUID -> id = reader.onlyId()
            Word.LOCKED -> isLocked = reader.onlyFlag()
            Word.CUSTOM_PROPERTY -> reader.property(properties)
            else -> reader.unexpected()
        }
    }

    private fun point(): Point = reader.onlyPoint().let { if (isUpsideDown) Point(it.x, -it.y) else it }

    /** The centre and the angles arcs were written with once. The angles say nothing the ends do not. */
    private fun oldArc() = reader.lists {
        when (it) {
            Word.AT -> center = point()
            Word.LENGTH -> reader.onlyLength()
            Word.ANGLES -> {
                reader.angle()
                reader.onlyAngle()
            }
            else -> reader.unexpected()
        }
    }

    private fun figure(): Figure = when (word) {
        Word.ARC -> arc()
        Word.CIRCLE -> Figure.Circle(center, radius)
        Word.RECTANGLE -> Figure.Rectangle(start, end, if (radius > 1) radius else 0)
        Word.BEZIER -> {
            if (points.size != BEZIER_POINTS) reader.fail("a Bézier curve has four points")
            val (start, first, second, end) = List(BEZIER_POINTS) { points[it] }
            Figure.Bezier(start, first, second, end)
        }
        Word.ELLIPSE -> Figure.Ellipse(center, majorRadius, minorRadius, rotation)
        Word.ELLIPSE_ARC -> Figure.Ellipse(center, majorRadius, minorRadius, rotation, startAngle, endAngle)
        else -> polygon()
    }

    private fun arc(): Figure {
        val middle = mid ?: return Figure.Arc.about(center, end, start).let {
            if (it.sweep > Angle.HALF) Figure.Arc.about(center, start, end) else it
        }
        val figure = Figure.arcOrSegment(start, middle, end)
        if (figure is Figure.Segment) return Figure.Polygon(Polyline(PointList.of(listOf(start, end))))
        return if (isUpsideDown && reader.version < Versions.ARCS_PAST_HALF) shortArc(figure as Figure.Arc) else figure
    }

    /** The arc as older versions drew it, that knew none of more than half a turn. */
    private fun shortArc(arc: Figure.Arc): Figure.Arc {
        val sweep = arc.sweep
        fun about(from: Point, to: Point, angle: Angle) = Figure.Arc.about(
            arcCenter(from.toReal(), to.toReal(), angle).rounded(),
            from,
            to,
        )
        return when {
            sweep > Angle.HALF -> about(end, start, Angle.FULL - sweep)
            sweep == Angle.HALF -> about(arc.start, arc.end, NEARLY_HALF)
            else -> arc
        }
    }

    /** A closed polygon ends where it starts in the file, and is closed here without that last point. */
    private fun polygon(): Figure {
        if (points.isEmpty()) reader.fail("a line has points")
        val isFilled = fill.kind != Fill.Kind.NONE
        if (isFilled && points.size > 2 && points.last() == points[points.size - 2]) points[points.size - 1] = points.first()
        val isPlain = startEnding.style == LineEnding.Style.NONE && endEnding.style == LineEnding.Style.NONE
        val isClosed = isPlain && points.size >= CLOSED_POINTS && points.first() == points.last()
        if (isClosed) points.removeLast()
        return Figure.Polygon(Polyline(points, closed = isClosed))
    }

    /** This as a shape on a sheet: one filled as its outline has the outline's colour for its own. */
    fun sheetGraphic(): Graphic {
        val graphic = graphic
        return if (graphic.fill.kind == Fill.Kind.OUTLINE) graphic.copy(fill = Fill(Fill.Kind.COLOR, graphic.stroke.color)) else graphic
    }

    /** Lines without a style of their own were dashed once. */
    fun dashOldLines() {
        val isOld = reader.version < Versions.DEFAULT_LINES_ARE_SOLID
        if (isOld && stroke.style == LineStyle.DEFAULT) stroke = stroke.copy(style = LineStyle.DASH)
    }

    private companion object {
        const val BEZIER_POINTS = 4
        const val CLOSED_POINTS = 4
        val NEARLY_HALF = Angle(179.5)
    }
}

/** Writes a shape. One of an area keeps to its own points, where any other closed polygon repeats its first. */
internal class ShapeWriter(private val writer: SyntaxWriter, private val isUpsideDown: Boolean, private val isArea: Boolean = false) {
    fun write(graphic: Graphic, isPrivate: Boolean, id: Uuid?, isLocked: Boolean, properties: Map<String, String>) = with(writer) {
        val figure = graphic.figure
        list(nameOf(figure)) {
            if (isPrivate) word("private")
            figure(figure)
            stroke(graphic.stroke, PLACES)
            lineEnding("start_shape", graphic.startEnding, PLACES)
            lineEnding("end_shape", graphic.endEnding, PLACES)
            fill(graphic.fill)
            id?.let { id(it) }
            if (isLocked) flag("locked", true)
            properties(properties)
        }
    }

    private fun nameOf(figure: Figure) = when (figure) {
        is Figure.Arc -> "arc"
        is Figure.Circle -> "circle"
        is Figure.Rectangle -> "rectangle"
        is Figure.Bezier -> "bezier"
        is Figure.Ellipse -> if (figure.isArc) "ellipse_arc" else "ellipse"
        is Figure.Polygon, is Figure.Segment -> "polyline"
    }

    private fun figure(figure: Figure) = with(writer) {
        when (figure) {
            is Figure.Arc -> {
                point("start", figure.start)
                point("mid", figure.mid)
                point("end", figure.end)
            }
            is Figure.Circle -> {
                point("center", figure.center)
                length("radius", figure.radius)
            }
            is Figure.Rectangle -> {
                point("start", figure.start)
                point("end", figure.end)
                if (figure.cornerRadius > 0) length("radius", figure.cornerRadius)
            }
            is Figure.Bezier -> points(listOf(figure.start, figure.startControl, figure.endControl, figure.end))
            is Figure.Segment -> points(listOf(figure.start, figure.end))
            is Figure.Polygon -> points(figure.line.points.toList() + listOfNotNull(repeatedPoint(figure.line)))
            is Figure.Ellipse -> ellipse(figure)
        }
    }

    private fun repeatedPoint(line: Polyline): Point? =
        line.first().takeIf { !isArea && line.isClosed && line.size > 1 && line.last() != line.first() }

    private fun ellipse(figure: Figure.Ellipse) {
        point("center", figure.center)
        length("major_radius", figure.majorRadius)
        length("minor_radius", figure.minorRadius)
        angle("rotation_angle", figure.rotation)
        figure.startAngle?.let { angle("start_angle", it) }
        figure.endAngle?.let { angle("end_angle", it) }
    }

    private fun points(points: List<Point>) = writer.list("pts") { points.forEach { point("xy", it) } }

    private fun point(name: String, p: Point) = writer.list(name) {
        units(p.x, PLACES)
        units(if (isUpsideDown) -p.y else p.y, PLACES)
    }

    private fun length(name: String, value: Int) = writer.list(name) { units(value, PLACES) }

    private fun angle(name: String, value: Angle) = writer.list(name) { tenDigits(value.degrees) }
}
