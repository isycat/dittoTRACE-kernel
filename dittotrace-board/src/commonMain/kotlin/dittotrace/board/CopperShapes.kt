package dittotrace.board

import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.box
import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Box
import dittotrace.geometry.Circle
import dittotrace.geometry.Disc
import dittotrace.geometry.Point
import dittotrace.geometry.Shape
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.cos
import dittotrace.geometry.keyPoints
import dittotrace.geometry.sin
import dittotrace.geometry.toList
import dittotrace.geometry.toReal
import dittotrace.maths.rounded
import dittotrace.maths.tan
import dittotrace.model.Layer
import dittotrace.model.isBetween
import kotlin.math.PI

/** The copper of the track, or what is [margin] wider on both sides. */
fun Track.shape(margin: Int = 0): Shape = when (this) {
    is TrackSegment -> ThickSegment(start, end, width + 2 * margin)
    is TrackArc -> Arc(start, mid, end, width + 2 * margin).let { if (it.isStraight) ThickSegment(start, end, width + 2 * margin) else it }
}

/** How far a signal goes along the track. */
val Track.length: Double get() = when (this) {
    is TrackSegment -> (end - start).toReal().length
    is TrackArc -> Arc(start, mid, end).length
}

/** The ring of the via on [layer]. */
fun Via.ring(layer: Layer): Disc = Disc(Circle(at, width(layer) / 2))

val Via.hole: ThickSegment get() = ThickSegment(at, at, drill)

/** The hole as wide as the widest that is drilled from either side. */
val Via.widestHole: ThickSegment get() = ThickSegment(at, at, maxOf(drill, stack.widestHole))

/** The box of the ring on the layer where it is widest, and of the hole. */
val Via.box: Box get() {
    val radius = (maxOf(stack.shapes.values.maxOf { it.size.x }, stack.widestHole) + 1) / 2
    return Box(at.x - radius, at.y - radius, at.x + radius + 1, at.y + radius + 1)
}

/** The width of the hole that drilling and milling from the sides leaves on copper [layer] of [board]; 0 for none. */
fun PadStack.clearedWidth(layer: Layer, board: Board): Int {
    val isCleared = front.mouth != null || back.mouth != null || secondDrill != null || thirdDrill != null
    if (!layer.isCopper || !isCleared) return 0
    fun drilled(drill: Drill?): Int = when {
        drill == null || drill.size.x <= 0 -> 0
        drill.first !in board.layers.enabled || drill.last !in board.layers.enabled -> 0
        isBetween(drill.first, drill.last, layer) -> if (drill.size.y > 0) minOf(drill.size.x, drill.size.y) else drill.size.x
        else -> 0
    }
    return maxOf(
        maxOf(front.mouth.widthAt(board.stackup, Layer.FRONT_COPPER, layer), back.mouth.widthAt(board.stackup, Layer.BACK_COPPER, layer)),
        maxOf(drilled(secondDrill), drilled(thirdDrill)),
    )
}

private fun HoleMouth?.widthAt(stackup: Stackup, surface: Layer, layer: Layer): Int {
    if (this == null || size <= 0) return 0
    val slope = if (isCone && tenthDegrees > 0) tan(tenthDegrees / 10.0 * PI / 360.0) else 0.0
    val reach = if (depth <= 0 && slope > 0.0) (size / 2.0 / slope).toInt() else depth
    val way = stackup.distance(surface, layer)
    return if (reach <= 0 || way >= reach) 0 else maxOf(0, size - (2.0 * way * slope).toInt())
}

/** The places where others join a copper shape. */
val BoardShape.joints: List<Point> get() {
    val figure = figure
    if (graphic.fill.kind != Fill.Kind.NONE && !graphic.fill.kind.isHatched) return listOf(figure.middle)
    return when (figure) {
        is Figure.Circle -> Circle(figure.center, figure.radius).keyPoints(withCenter = false).map { it.at }
        is Figure.Arc -> listOf(figure.mid, figure.start, figure.end)
        is Figure.Segment -> listOf(figure.start, figure.end)
        is Figure.Bezier -> listOf(figure.start, figure.end)
        is Figure.Polygon -> figure.line.points.toList()
        is Figure.Rectangle ->
            listOf(figure.start, Point(figure.end.x, figure.start.y), figure.end, Point(figure.start.x, figure.end.y))
        is Figure.Ellipse -> ellipseJoints(figure)
    }
}

private val Figure.middle: Point get() = when (this) {
    is Figure.Circle -> center
    is Figure.Arc -> center
    is Figure.Ellipse -> center
    else -> box().center
}

private fun ellipseJoints(ellipse: Figure.Ellipse): List<Point> {
    val from = ellipse.startAngle
    val to = ellipse.endAngle
    if (from == null || to == null) {
        val major = Point(ellipse.majorRadius, 0).let { ellipse.rotation.turned(it) }
        val minor = Point(0, ellipse.minorRadius).let { ellipse.rotation.turned(it) }
        return listOf(major, -major, minor, -minor).map { ellipse.center + it }
    }
    val curve = ellipse.curve()
    return listOf(curve.startAngle, curve.endAngle, (curve.startAngle + curve.endAngle) / 2.0).map(curve::pointAt)
}

private fun Angle.turned(p: Point) = Point((p.x * cos() - p.y * sin()).rounded(), (p.x * sin() + p.y * cos()).rounded())
