package dittotrace.drawing.format

import dittotrace.drawing.Figure
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.yaml.LineValues
import dittotrace.yaml.ValueKind

/** The kinds of figures in files, each with the word for it and what follows that. */
enum class FigureKind(val word: String, val places: List<String>, val canBeOpen: Boolean = false) {
    LINE("line", listOf("x,y", "x,y"), canBeOpen = true),
    RECTANGLE("rectangle", listOf("x,y", "x,y")),
    CIRCLE("circle", listOf("x,y")),
    ARC("arc", listOf("x,y", "~x,y", "x,y"), canBeOpen = true),
    CURVE("curve", listOf("x,y", "x,y", "x,y", "x,y"), canBeOpen = true),
    ELLIPSE("ellipse", listOf("x,y", "radius,radius"), canBeOpen = true),

    /** Closed, its corners in the entry `outline` beside the line. */
    POLYGON("polygon", emptyList()),

    /** As a polygon, but open. */
    PATH("path", emptyList(), canBeOpen = true),
    ;

    val hasOutline: Boolean get() = places.isEmpty()

    companion object {
        fun of(figure: Figure): FigureKind = when (figure) {
            is Figure.Segment -> LINE
            is Figure.Rectangle -> RECTANGLE
            is Figure.Circle -> CIRCLE
            is Figure.Arc -> ARC
            is Figure.Bezier -> CURVE
            is Figure.Ellipse -> ELLIPSE
            is Figure.Polygon -> if (figure.line.isClosed) POLYGON else PATH
        }
    }
}

/** The middle of an arc, with a `~` before it. */
private val MIDDLE: ValueKind<Point> = ValueKind(
    "~x,y",
    { point(it, "~") },
    { if (skipMark('~')) point() else fail("The middle of the arc should be here, as ~10,20") },
)

/** `line 1,2 3,4`: where a figure is. */
class FigureWords(form: Words, private val kind: FigureKind) {
    private val places = kind.places.map { form.first(it, if (it.startsWith("~")) MIDDLE else ValueKind.PLACE) }
    private val radius = form.length(if (kind == FigureKind.CIRCLE) "radius" else "corners")
    private val edge = form.word("through", ValueKind.PLACE)
    private val rotation = form.word("turned", ValueKind.ANGLE)
    private val part = form.word("part", ValueKind.ANGLE and ValueKind.ANGLE)

    fun set(values: LineValues, figure: Figure) = when (figure) {
        is Figure.Segment -> values.places(listOf(figure.start, figure.end))
        is Figure.Rectangle -> {
            values.places(listOf(figure.start, figure.end))
            values.say(radius, figure.cornerRadius, 0)
        }
        is Figure.Circle -> {
            values.places(listOf(figure.center))
            // One that was drawn to another side keeps the point it was drawn to.
            if (figure == Figure.Circle(figure.center, figure.radius)) values[radius] = figure.radius else values[edge] = figure.edge
        }
        is Figure.Arc -> values.places(listOf(figure.start, figure.mid, figure.end))
        is Figure.Bezier -> values.places(listOf(figure.start, figure.startControl, figure.endControl, figure.end))
        is Figure.Ellipse -> {
            values.places(listOf(figure.center, Point(figure.majorRadius, figure.minorRadius)))
            values.say(rotation, figure.rotation, Angle.ZERO)
            values[part] = figure.startAngle?.let { start -> figure.endAngle?.let { start to it } }
        }
        is Figure.Polygon -> {}
    }

    private fun LineValues.places(points: List<Point>) = points.forEachIndexed { i, point -> this[places[i]] = point }

    /** The figure that [values] say, a polygon or a path with the corners of its [outline]. */
    fun get(values: LineValues, outline: Polyline?): Figure {
        val at = places.map { checkNotNull(values[it]) }
        return when (kind) {
            FigureKind.LINE -> Figure.Segment(at[0], at[1])
            FigureKind.RECTANGLE -> Figure.Rectangle(at[0], at[1], values[radius] ?: 0)
            FigureKind.CIRCLE -> values[edge]?.let { Figure.Circle(at[0], it) } ?: Figure.Circle(at[0], values[radius] ?: 0)
            FigureKind.ARC -> Figure.arcOrSegment(at[0], at[1], at.last())
            FigureKind.CURVE -> Figure.Bezier(at[0], at[1], at[at.lastIndex - 1], at.last())
            FigureKind.ELLIPSE -> {
                val ends = values[part]
                Figure.Ellipse(at[0], at[1].x, at[1].y, values[rotation] ?: Angle.ZERO, ends?.first, ends?.second)
            }
            FigureKind.POLYGON, FigureKind.PATH -> Figure.Polygon(outline ?: Polyline(closed = kind == FigureKind.POLYGON))
        }
    }
}
