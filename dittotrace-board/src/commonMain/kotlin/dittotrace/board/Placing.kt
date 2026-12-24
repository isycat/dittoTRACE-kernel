package dittotrace.board

import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.LineEnding
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.geometry.Polygon
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Transform
import dittotrace.maths.atan2
import dittotrace.maths.cos
import dittotrace.maths.hypot
import dittotrace.maths.rounded
import dittotrace.maths.sin
import kotlin.math.abs
import kotlin.math.sqrt

/** How far lines that stand for curves may be from them. */
const val CURVE_ERROR: Int = 5_000

/** The length [length] of something in a frame that this puts on the board. */
fun Transform.applyToLength(length: Int): Int = if (hasUnitScale) length else (length * lengthScale).rounded()

/** This figure where [transform] puts it. What it makes of a circle or a rectangle can be an ellipse or a polygon. */
fun Figure.placed(transform: Transform): Figure = when (this) {
    is Figure.Segment -> Figure.Segment(transform.apply(start), transform.apply(end))
    is Figure.Rectangle -> placedRectangle(this, transform)
    is Figure.Circle -> if (transform.hasOneScale) {
        Figure.Circle(transform.apply(center), transform.apply(edge))
    } else {
        Figure.Ellipse(center, radius, radius).placed(transform)
    }
    is Figure.Arc -> if (transform.hasOneScale) {
        Figure.Arc.through(transform.apply(start), transform.apply(mid), transform.apply(end))
    } else {
        Figure.Ellipse(center, radius, radius, Angle.ZERO, startAngle, startAngle + sweep).placed(transform)
    }
    is Figure.Bezier -> Figure.Bezier(
        transform.apply(start),
        transform.apply(startControl),
        transform.apply(endControl),
        transform.apply(end),
    )
    is Figure.Ellipse -> placedEllipse(this, transform)
    is Figure.Polygon -> Figure.Polygon(line.placed(transform))
}

private fun placedRectangle(rectangle: Figure.Rectangle, transform: Transform): Figure {
    val isStraight = transform.rotation.isCardinal && (rectangle.cornerRadius == 0 || transform.hasOneScale)
    if (isStraight) {
        val box = Box.ofCorners(transform.apply(rectangle.start), transform.apply(rectangle.end))
        return Figure.Rectangle(box.origin, box.end, transform.applyToLength(rectangle.cornerRadius))
    }
    if (rectangle.cornerRadius > 0) return Figure.Polygon(rectangle.outline(CURVE_ERROR).apply { forgetArcs() }.placed(transform))
    val (start, end) = rectangle
    val corners = listOf(start, Point(end.x, start.y), end, Point(start.x, end.y))
    return Figure.Polygon(Polyline(corners.map(transform::apply), closed = true))
}

/** An ellipse scaled along other axes than its own is still one, with other axes. */
private fun placedEllipse(ellipse: Figure.Ellipse, transform: Transform): Figure.Ellipse {
    val center = transform.apply(ellipse.center)
    if (transform.hasOneScale) {
        return ellipse.copy(
            center = center,
            majorRadius = transform.applyToLength(ellipse.majorRadius),
            minorRadius = transform.applyToLength(ellipse.minorRadius),
            rotation = ellipse.rotation - transform.rotation,
        )
    }
    // The columns are where the ends of the two axes come to.
    val turn = -transform.rotation.radians
    val own = ellipse.rotation.radians
    fun column(x: Double, y: Double): Pair<Double, Double> {
        val scaledX = transform.scaleX * (x * cos(own) - y * sin(own))
        val scaledY = transform.scaleY * (x * sin(own) + y * cos(own))
        return (scaledX * cos(turn) - scaledY * sin(turn)) to (scaledX * sin(turn) + scaledY * cos(turn))
    }
    val (ax, ay) = column(ellipse.majorRadius.toDouble(), 0.0)
    val (bx, by) = column(0.0, ellipse.minorRadius.toDouble())
    val a = ax * ax + ay * ay
    val b = ax * bx + ay * by
    val c = bx * bx + by * by
    val spread = hypot(a - c, 2.0 * b)
    val major = sqrt(maxOf(0.0, (a + c + spread) / 2))
    val minor = sqrt(maxOf(0.0, (a + c - spread) / 2))
    val (x, y) = when {
        abs(b) > SMALLEST -> ((a + c + spread) / 2 - c) to b
        a >= c -> 1.0 to 0.0
        else -> 0.0 to 1.0
    }
    val shift = Angle.ofRadians(-atan2(y, x))
    return Figure.Ellipse(
        center,
        major.rounded(),
        minor.rounded(),
        Angle.ofRadians(atan2(ay * x + by * y, ax * x + bx * y)),
        ellipse.startAngle?.let { it + shift },
        ellipse.endAngle?.let { it + shift },
    )
}

/** The line where [transform] puts it. Its arcs stay arcs where they can. */
fun Polyline.placed(transform: Transform): Polyline {
    val placed = Polyline()
    if (arcs.isEmpty() || !transform.hasOneScale) {
        for (i in 0 until size) placed.add(transform.apply(this[i]), allowDuplicate = true)
    } else {
        var i = 0
        while (i < size) {
            val index = arcIndex(i)
            if (index < 0) {
                placed.add(transform.apply(this[i++]))
                continue
            }
            val arc = arcs[index]
            placed.add(
                if (arc.start != arc.end) {
                    Arc(transform.apply(arc.start), transform.apply(arc.mid), transform.apply(arc.end))
                } else {
                    Arc.about(transform.apply(arc.center), transform.apply(arc.start), arc.sweep)
                },
            )
            while (i < size && arcIndex(i) == index) i++
        }
    }
    placed.isClosed = isClosed
    return placed
}

private fun PolygonSet.placed(transform: Transform) = PolygonSet(polygons.mapTo(ArrayList(polygons.size)) { it.placed(transform) })

private fun Polygon.placed(transform: Transform): Polygon = map { it.placed(transform) }

fun Graphic.placed(transform: Transform): Graphic = copy(
    figure = figure.placed(transform),
    stroke = if (transform.hasUnitScale) stroke else stroke.copy(width = transform.applyToLength(maxOf(0, stroke.width))),
    startEnding = startEnding.placed(transform),
    endEnding = endEnding.placed(transform),
)

private fun LineEnding.placed(transform: Transform) = if (transform.hasUnitScale || style == LineEnding.Style.NONE) {
    this
} else {
    copy(
        length = transform.applyToLength(length),
        width = transform.applyToLength(width),
        stroke = stroke.copy(width = transform.applyToLength(stroke.width)),
    )
}

/** Text in a box turns with its frame, so only a text of its own is [kept][isUpright] the right way up. */
private fun TextFormat.placed(transform: Transform, isUpright: Boolean = isKeptUpright): TextFormat = copy(
    size = if (transform.hasUnitScale) {
        size
    } else {
        Point((size.x * transform.scaleX).rounded(), (size.y * transform.scaleY).rounded())
    },
    thickness = transform.applyToLength(thickness),
    angle = uprightAngle((angle + transform.rotation).normalized(), isUpright),
)

/** The angle a text in a footprint is drawn at, the other way round where that is needed to read it. */
private fun uprightAngle(angle: Angle, isKeptUpright: Boolean): Angle = when {
    !isKeptUpright -> angle
    angle > Angle.THREE_QUARTER -> angle - Angle.FULL
    angle > Angle.QUARTER -> angle - Angle.HALF
    else -> angle
}

fun BoardText.placed(transform: Transform): BoardText = placed(transform, content.format.isKeptUpright)

internal fun BoardText.placed(transform: Transform, isUpright: Boolean): BoardText =
    copy(content = content.copy(format = content.format.placed(transform, isUpright)), at = transform.apply(at))

/** The angle of the text turns the frame, so a rectangle keeps its sides along the axes and only moves with its middle. */
private fun placedFrame(outline: Figure, transform: Transform): Figure {
    if (outline !is Figure.Rectangle) return outline.placed(transform)
    val box = Box.ofCorners(outline.start, outline.end)
    val center = transform.apply(Point(box.left + (box.width / 2).toInt(), box.top + (box.height / 2).toInt()))
    val reach = Point(
        abs(((box.width / 2) * transform.scaleX).rounded()),
        abs(((box.height / 2) * transform.scaleY).rounded()),
    )
    return Figure.Rectangle(center - reach, center + reach)
}

fun BoardTextBox.placed(transform: Transform): BoardTextBox = copy(
    content = content.copy(format = content.format.placed(transform, isUpright = false)),
    outline = placedFrame(outline, transform),
    margins = if (transform.hasUnitScale) {
        margins
    } else {
        margins.copy(
            left = transform.applyToLength(margins.left),
            top = transform.applyToLength(margins.top),
            right = transform.applyToLength(margins.right),
            bottom = transform.applyToLength(margins.bottom),
        )
    },
    border = if (transform.hasUnitScale) border else border.copy(width = transform.applyToLength(border.width)),
)

private fun TableBody.placed(transform: Transform): TableBody = copy(
    columnWidths = columnWidths.map { (it * transform.scaleX).rounded() },
    rowHeights = rowHeights.map { (it * transform.scaleY).rounded() },
    cells = cells.map { it.copy(box = it.box.placed(transform)) },
    border = border.copy(width = transform.applyToLength(border.width)),
    separators = separators.copy(width = transform.applyToLength(separators.width)),
)

private fun Dimension.placed(transform: Transform): Dimension = copy(
    kind = when (kind) {
        is Dimension.Aligned -> kind.copy(
            height = transform.applyToLength(kind.height),
            extensionHeight = transform.applyToLength(kind.extensionHeight),
        )
        is Dimension.Orthogonal -> kind.copy(
            height = transform.applyToLength(kind.height),
            extensionHeight = transform.applyToLength(kind.extensionHeight),
        )
        is Dimension.Radial -> kind.copy(leaderLength = transform.applyToLength(kind.leaderLength))
        is Dimension.Leader, Dimension.Center -> kind
    },
    start = transform.apply(start),
    end = transform.apply(end),
    text = text.placed(transform),
    lines = lines.copy(
        width = transform.applyToLength(lines.width),
        arrowLength = transform.applyToLength(lines.arrowLength),
        extensionOffset = transform.applyToLength(lines.extensionOffset),
    ),
)

/** A drawing of a footprint where [transform] puts it on the board. */
fun BoardDrawing.placed(transform: Transform): BoardDrawing = when (this) {
    is BoardShape -> copy(graphic = graphic.placed(transform), maskMargin = maskMargin?.let(transform::applyToLength))
    is BoardText -> placed(transform)
    is BoardTextBox -> placed(transform)
    is BoardTable -> copy(body = body.placed(transform))
    is GeneratedTable -> copy(body = body.placed(transform))
    is Dimension -> placed(transform)
    is BoardPicture -> copy(
        at = transform.apply(at),
        rotation = (rotation + transform.rotation).normalized(),
        scale = scale * transform.lengthScale,
    )
    is Barcode -> copy(
        at = transform.apply(at),
        angle = (angle + transform.rotation).normalized(),
        size = Point((size.x * transform.scaleX).rounded(), (size.y * transform.scaleY).rounded()),
        textHeight = transform.applyToLength(textHeight),
        margin = Point((margin.x * transform.scaleX).rounded(), (margin.y * transform.scaleY).rounded()),
    )
    is AlignmentTarget -> copy(at = transform.apply(at), size = transform.applyToLength(size), width = transform.applyToLength(width))
    is DrillMap -> this
    is LocalGrid -> copy(at = transform.apply(at), rotation = (rotation + transform.rotation).normalized())
}

/**
 * The sizes that [transform] gives to what is in a pad turned by [angle]. What is round grows evenly, and so stays round; the rest
 * grows along the axes of the pad.
 */
internal fun PadStack.scaled(transform: Transform, angle: Angle): PadStack {
    val c = angle.cos().let { it * it }
    val s = angle.sin().let { it * it }
    val own = Transform(
        scaleX = transform.scaleX * c + transform.scaleY * s,
        scaleY = transform.scaleX * s + transform.scaleY * c,
    )
    fun even(size: Point) = Point(transform.applyToLength(size.x), transform.applyToLength(size.y))
    fun Drill.scaled() = copy(size = if (isSlot) own.apply(size) else even(size))
    fun SideFinish.scaled() = copy(mouth = mouth?.let { it.copy(size = transform.applyToLength(it.size)) })
    return withShapes { shape ->
        shape.copy(
            size = if (shape.kind == PadShape.Kind.CIRCLE) even(shape.size) else own.apply(shape.size),
            offset = own.apply(shape.offset),
            delta = own.apply(shape.delta),
            primitives = shape.primitives.map { it.copy(figure = it.figure.placed(own), width = own.applyToLength(maxOf(0, it.width))) },
        )
    }.copy(
        drill = drill?.scaled(),
        secondDrill = secondDrill?.scaled(),
        thirdDrill = thirdDrill?.scaled(),
        front = front.scaled(),
        back = back.scaled(),
    )
}

fun ReferencePoint.placed(transform: Transform): ReferencePoint = copy(at = transform.apply(at), size = transform.applyToLength(size))

/** A zone of a footprint where [transform] puts it. */
fun Zone.placed(transform: Transform): Zone = copy(
    outline = outline?.placed(transform),
    fills = fills.mapValues { (_, fill) -> ZoneFill(fill.polygons.placed(transform), fill.islands) },
)

private const val SMALLEST = 1e-12
