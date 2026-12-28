package dittotrace.easyeda

import dittotrace.board.Drill
import dittotrace.board.Pad
import dittotrace.board.PadPrimitive
import dittotrace.board.PadShape
import dittotrace.board.PadStack
import dittotrace.drawing.Figure
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.RealPoint
import dittotrace.geometry.contains
import dittotrace.geometry.normalized
import dittotrace.geometry.rotated
import dittotrace.geometry.toList
import dittotrace.model.Layer
import dittotrace.model.LayerSet
import dittotrace.model.Uuid
import dittotrace.model.plus
import kotlin.math.abs
import kotlin.math.max
import kotlin.random.Random

/** Reads the pads and holes of a footprint of EasyEDA. */
internal class PadReader(private val frame: Frame, private val random: Random) {
    /** Null where the pad has no size or is on no copper. */
    fun pad(shape: Shape): Pad? {
        val size = Point(frame.length(shape.number(WIDTH)), frame.length(shape.number(WIDTH + 1)))
        val points = shape.points(POINTS).map(frame::place)
        val isPolygon = shape.text(1) == "POLYGON" && points.size > 2
        if (!isPolygon && (size.x <= 0 || size.y <= 0)) return null
        val drill = drill(shape, size)
        val layers = if (drill != null) THROUGH else LAYERS[shape.text(LAYER)] ?: return null
        val kind = kind(shape, drill)
        val center = frame.place(shape.point(2))
        val at = if (isPolygon && drill == null) insideOf(points, center) else center
        val pad = Pad(
            Uuid.random(random),
            number = if (kind == Pad.Kind.HOLE) "" else numberOf(shape.text(NUMBER)),
            kind = kind,
            at = at,
            stack = PadStack(if (isPolygon) polygon(points, at) else plain(shape.text(1), size), drill),
            layers = layers,
            // The points of a polygon are turned already.
            angle = if (isPolygon) Angle.ZERO else Angle(shape.number(TURN)).normalized(),
            maskMargin = frame.length(shape.number(MASK)).takeIf { abs(it - USUAL_MASK) > NEAR && it != 0 },
        )
        return if (drill == null) pad.withPaste(frame.length(shape.number(PASTE)), size) else pad
    }

    private fun kind(shape: Shape, drill: Drill?) = when {
        drill == null -> Pad.Kind.SURFACE
        shape.text(PLATED) == "N" -> Pad.Kind.HOLE
        else -> Pad.Kind.PLATED_HOLE
    }

    /** A pad whose paste is taken off as a whole gets it from areas that are drawn on the layer of the paste. */
    private fun Pad.withPaste(margin: Int, size: Point): Pad = when {
        margin == 0 -> this
        2 * margin.toLong() + minOf(size.x, size.y) <= 0 -> copy(layers = layers - PASTES)
        else -> copy(pasteMargin = margin)
    }

    /** Pins that belong together are written as `A(1)`, with the number of the pad in the brackets. */
    private fun numberOf(text: String) = IN_BRACKETS.matchEntire(text)?.groupValues?.get(1) ?: text.trim()

    private fun plain(kind: String, size: Point) = when {
        kind == "RECT" -> PadShape(PadShape.Kind.RECTANGLE, size)
        size.x == size.y -> PadShape(PadShape.Kind.CIRCLE, size)
        else -> PadShape(PadShape.Kind.OVAL, size)
    }

    private fun polygon(points: List<Point>, at: Point) = PadShape(
        PadShape.Kind.CUSTOM,
        Point(ANCHOR, ANCHOR),
        primitives = listOf(PadPrimitive(Figure.Polygon(Polyline(points.map { it - at }, closed = true)), isFilled = true)),
    )

    /** [center] if it is in the outline of [points], or else the middle of the largest three neighbours that is. */
    private fun insideOf(points: List<Point>, center: Point): Point {
        val outline = Polyline(points, closed = true)
        if (outline.contains(center)) return center
        return outline.points.toList().let { all ->
            all.indices.map { i -> Triple(all[i], all[(i + 1) % all.size], all[(i + 2) % all.size]) }
        }
            .sortedByDescending { (a, b, c) -> abs((b - a).cross(c - a)) }
            .map { (a, b, c) -> a + ((b - a) + (c - a)) / CORNERS }
            .firstOrNull { outline.contains(it) } ?: center
    }

    private fun drill(shape: Shape, size: Point): Drill? {
        val width = frame.length(shape.number(RADIUS) * 2)
        if (width <= 0) return null
        val length = frame.length(shape.number(SLOT_LENGTH))
        if (length <= width) return Drill(Point(width, width))
        val ends = shape.points(SLOT)
        // The slot is as long as the pad is, unless its ends say otherwise. They are turned with the pad.
        val way = if (ends.size ==
            2
        ) {
            (ends[1] - ends[0]).rotated(Angle(-shape.number(TURN)))
        } else {
            RealPoint(size.x.toDouble(), size.y.toDouble())
        }
        return Drill(if (abs(way.x) > abs(way.y)) Point(length, width) else Point(width, length), isSlot = true)
    }

    fun hole(shape: Shape): Pad? {
        val width = frame.length(shape.number(HOLE_RADIUS) * 2)
        if (width <= 0) return null
        val size = Point(width, width)
        return Pad(
            Uuid.random(random),
            "",
            Pad.Kind.HOLE,
            frame.place(shape.point(1)),
            PadStack(PadShape(PadShape.Kind.CIRCLE, size), Drill(size)),
            THROUGH,
        )
    }

    fun via(shape: Shape): Pad? {
        val width = frame.length(shape.number(VIA_WIDTH))
        val hole = frame.length(shape.number(VIA_RADIUS) * 2)
        if (hole <= 0) return null
        val ring = max(width, hole)
        val stack = PadStack(PadShape(PadShape.Kind.CIRCLE, Point(ring, ring)), Drill(Point(hole, hole)))
        return Pad(Uuid.random(random), "", Pad.Kind.PLATED_HOLE, frame.place(shape.point(1)), stack, LayerSet.ALL_COPPER)
    }

    private companion object {
        const val WIDTH = 4
        const val LAYER = 6
        const val NUMBER = 8
        const val RADIUS = 9
        const val POINTS = 10
        const val TURN = 11
        const val SLOT_LENGTH = 13
        const val SLOT = 14
        const val PLATED = 15
        const val PASTE = 17
        const val MASK = 18
        const val HOLE_RADIUS = 3
        const val VIA_WIDTH = 3
        const val VIA_RADIUS = 5
        const val CORNERS = 3

        /** How far EasyEDA opens the mask around a pad if nobody says otherwise. The board has a rule for it, which is to be used then. */
        const val USUAL_MASK = 50_000
        const val NEAR = 2_000

        /** What a polygon is drawn on is no larger than need be. */
        const val ANCHOR = 5_000
        val IN_BRACKETS = Regex(""".*\((.+)\)""")
        val THROUGH = LayerSet.ALL_COPPER + Layer.FRONT_MASK + Layer.BACK_MASK
        val PASTES = Layer.FRONT_PASTE + Layer.BACK_PASTE
        val LAYERS = mapOf(
            "1" to Layer.FRONT_COPPER + Layer.FRONT_MASK + Layer.FRONT_PASTE,
            "2" to Layer.BACK_COPPER + Layer.BACK_MASK + Layer.BACK_PASTE,
            "11" to THROUGH,
        )
    }
}
