package dittotrace.board

import dittotrace.drawing.Fill
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.drawing.addTo
import dittotrace.drawing.shapes
import dittotrace.geometry.Angle
import dittotrace.geometry.Box
import dittotrace.geometry.ChamferedCorners
import dittotrace.geometry.Circle
import dittotrace.geometry.CompoundShape
import dittotrace.geometry.CornerStyle
import dittotrace.geometry.Disc
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Rectangle
import dittotrace.geometry.Segment
import dittotrace.geometry.Shape
import dittotrace.geometry.SimplePolygon
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.Transform
import dittotrace.geometry.addCircle
import dittotrace.geometry.addOval
import dittotrace.geometry.addRoundedRectangle
import dittotrace.geometry.addTrapezoid
import dittotrace.geometry.fracture
import dittotrace.geometry.inflate
import dittotrace.geometry.rotated
import dittotrace.geometry.simplify
import dittotrace.maths.rounded
import dittotrace.model.Layer
import kotlin.math.abs
import kotlin.math.sqrt

/** A pad where its footprint puts it on the board, and the copper and the hole it has there. */
class PlacedPad(val pad: Pad, private val transform: Transform) {
    val at: Point = transform.apply(pad.at)
    val angle: Angle = (pad.angle + transform.rotation).normalized()

    /** What the footprint's scale comes to along the axes of the pad. */
    private val scale: Point2 = if (transform.hasUnitScale) {
        Point2(1.0, 1.0)
    } else {
        val c = pad.angle.cos().let { it * it }
        val s = pad.angle.sin().let { it * it }
        Point2(transform.scaleX * c + transform.scaleY * s, transform.scaleX * s + transform.scaleY * c)
    }

    private class Point2(val x: Double, val y: Double)

    fun size(layer: Layer): Point {
        val shape = pad.stack.shape(layer)
        return if (shape.kind == PadShape.Kind.CIRCLE) {
            Point(transform.applyToLength(shape.size.x), transform.applyToLength(shape.size.y))
        } else {
            scaled(shape.size)
        }
    }

    private fun scaled(p: Point) = if (transform.hasUnitScale) p else Point((p.x * scale.x).rounded(), (p.y * scale.y).rounded())

    /** Where the middle of the copper on [layer] is. */
    fun center(layer: Layer): Point = pad.stack.shape(layer).offset.let { if (it == Point.ZERO) at else at + scaled(it).rotated(angle) }

    /** The places tracks go to: the middles of the shapes. */
    val centers: List<Point> by lazy(LazyThreadSafetyMode.PUBLICATION) { pad.stack.shapes.keys.map(::center).distinct().sorted() }

    /** The pad in the middle of the plane without its turn, with the copper of [layer] about that point. */
    fun upright(layer: Layer): PlacedPad {
        val stack = pad.stack.withShapes { if (it == pad.stack.shape(layer)) it.copy(offset = Point.ZERO) else it }
        return PlacedPad(pad.copy(at = Point.ZERO, stack = stack), transform.copy(offset = Point.ZERO, rotation = -pad.angle))
    }

    /** The hole, or null for a pad without one. */
    val hole: ThickSegment? = pad.stack.drill?.let { drill ->
        val halfX = drill.size.x / 2
        val halfY = drill.size.y / 2
        val radius = if (drill.size.x == drill.size.y) halfX else minOf(halfX, halfY)
        val reach = if (drill.size.x == drill.size.y) Point.ZERO else Point(halfX - radius, halfY - radius).rotated(angle)
        ThickSegment(Segment(at - reach, at + reach), 2 * radius)
    }

    /** The hole as wide as the widest that is drilled from either side. */
    val widestHole: ThickSegment? = hole?.let { if (pad.stack.widestHole > it.width) ThickSegment(at, at, pad.stack.widestHole) else it }

    private val shapes: Map<Layer, Shape> by lazy(LazyThreadSafetyMode.PUBLICATION) { pad.stack.shapes.mapValues { shapeOn(it.key) } }

    /** The copper on [layer], or on the outer layer that a mask or paste goes with. */
    fun shape(layer: Layer): Shape = shapes[pad.stack.shapeLayer(layer)] ?: shapes.getValue(Layer.FRONT_COPPER)

    /** All the copper and the hole. */
    val box: Box by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val copper = shapes.values.fold(Box.EMPTY) { box, shape -> box.merged(shape.box) }
        widestHole?.let { copper.merged(it.box).merged(checkNotNull(hole).box) } ?: copper
    }

    /** How far from [at] the copper and the hole reach. */
    val radius: Int by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val corners = pad.stack.shapes.keys.flatMap { layer ->
            area(layer, 0, CURVE_ERROR, ErrorSide.OUTSIDE).polygons.flatMap { it.outline.points.toList() }
        }
        val copper = corners.maxOfOrNull { (it - at).length } ?: 0
        maxOf(copper, hole?.let { maxOf(it.box.width, it.box.height).toInt() / 2 } ?: 0)
    }

    private fun shapeOn(layer: Layer): Shape {
        val own = pad.stack.shape(layer)
        val size = size(layer)
        val middle = center(layer)
        val base = when (if (own.kind == PadShape.Kind.CUSTOM) own.anchor else own.kind) {
            PadShape.Kind.CIRCLE -> listOf(Disc(Circle(middle, size.x / 2)))
            PadShape.Kind.OVAL -> listOf(oval(size, middle))
            PadShape.Kind.CHAMFERED_RECTANGLE ->
                listOf(
                    SimplePolygon(PolygonSet().also { it.addRectangle(own, size, middle, 0, CURVE_ERROR, ErrorSide.INSIDE) }.outline(0)),
                )
            else -> rectangle(own, size, middle)
        }
        val parts = if (own.kind == PadShape.Kind.CUSTOM) base + primitives(own).flatMap { it.shapesAt(middle) } else base
        return parts.singleOrNull() ?: CompoundShape(parts)
    }

    private fun oval(size: Point, middle: Point): Shape {
        val halfX = size.x / 2
        val halfY = size.y / 2
        val radius = minOf(halfX, halfY)
        val reach = Point(halfX - radius, halfY - radius).rotated(angle)
        return if (size.x == size.y) Disc(Circle(middle, halfX)) else ThickSegment(middle - reach, middle + reach, radius * 2)
    }

    private fun rectangle(own: PadShape, size: Point, middle: Point): List<Shape> {
        val radius = if (own.kind == PadShape.Kind.ROUNDED_RECTANGLE) cornerRadius(own, size) else 0
        val x = size.x / 2 - radius
        val y = size.y / 2 - radius
        if (radius > 0 && x < LEAST_SIDE && y < LEAST_SIDE) return listOf(Disc(Circle(middle, radius)))
        val (dx, dy) = if (own.kind == PadShape.Kind.TRAPEZOID) scaled(own.delta) / 2 else Point.ZERO
        val corners = listOf(Point(-x - dy, y + dx), Point(x + dy, y - dx), Point(x - dy, -y + dx), Point(-x + dy, -y - dx))
            .map { middle + it.rotated(angle) }
        val (a, b, c, d) = corners
        val isUpright = (a.y == b.y && b.x == c.x && c.y == d.y && d.x == a.x) || (a.x == b.x && b.y == c.y && c.x == d.x && d.y == a.y)
        val inside = if (isUpright) {
            Rectangle(Point(minOf(a.x, c.x), minOf(a.y, c.y)), Point(abs(c.x - a.x), abs(c.y - a.y)))
        } else {
            SimplePolygon(Polyline(corners, closed = true))
        }
        return if (radius ==
            0
        ) {
            listOf(inside)
        } else {
            listOf(inside) + corners.indices.map { ThickSegment(corners[it], corners[(it + 1) % 4], radius * 2) }
        }
    }

    /** The radius of the round corners of a shape of this pad that is of a [size]. */
    fun cornerRadius(own: PadShape, size: Point) = (minOf(size.x, size.y) * own.cornerRatio).rounded()

    private fun PolygonSet.addRectangle(own: PadShape, size: Point, middle: Point, clearance: Int, error: Int, side: ErrorSide) {
        val isCut = own.kind == PadShape.Kind.CHAMFERED_RECTANGLE
        addRoundedRectangle(
            middle,
            size,
            cornerRadius(own, size),
            error,
            side,
            angle,
            if (isCut) own.chamferRatio else 0.0,
            if (isCut) own.chamferedCorners() else ChamferedCorners(),
            clearance,
        )
    }

    private fun PadShape.chamferedCorners() = ChamferedCorners(
        topLeft = PadShape.Corner.TOP_LEFT in chamfered,
        topRight = PadShape.Corner.TOP_RIGHT in chamfered,
        bottomRight = PadShape.Corner.BOTTOM_RIGHT in chamfered,
        bottomLeft = PadShape.Corner.BOTTOM_LEFT in chamfered,
    )

    /** What is drawn in the shape, in the frame of the pad. */
    private fun primitives(own: PadShape): List<Graphic> = own.primitives.filterNot { it.isGuide }.map {
        val graphic = Graphic(it.figure, Stroke(it.width), if (it.isFilled) Fill(Fill.Kind.OUTLINE) else Fill.NONE)
        if (transform.hasUnitScale) graphic else graphic.placed(Transform(scaleX = scale.x, scaleY = scale.y))
    }

    private fun Graphic.shapesAt(middle: Point) = shapes(CURVE_ERROR).map { it.rotated(angle).moved(middle) }

    /** The copper on [layer] grown by [clearance], off by [error] at most on the side [side]. */
    fun area(layer: Layer, clearance: Int, error: Int, side: ErrorSide): PolygonSet = PolygonSet().also { target ->
        val own = pad.stack.shape(layer)
        val size = size(layer)
        val middle = center(layer)
        when (own.kind) {
            PadShape.Kind.CIRCLE, PadShape.Kind.OVAL -> if (own.kind == PadShape.Kind.CIRCLE || size.x == size.y) {
                target.addCircle(middle, size.x / 2 + clearance, error, side, LEAST_SEGMENTS)
            } else {
                val radius = minOf(size.x / 2, size.y / 2)
                val reach = Point(size.x / 2 - radius, size.y / 2 - radius).rotated(angle)
                target.addOval(middle - reach, middle + reach, (radius + clearance) * 2, error, side, LEAST_SEGMENTS)
            }
            PadShape.Kind.RECTANGLE -> target.addTrapezoid(middle, size, angle, 0, 0, clearance, error, side)
            PadShape.Kind.TRAPEZOID ->
                scaled(own.delta).let { target.addTrapezoid(middle, size, angle, it.x / 2, it.y / 2, clearance, error, side) }
            PadShape.Kind.ROUNDED_RECTANGLE, PadShape.Kind.CHAMFERED_RECTANGLE -> target.addRectangle(
                own,
                size,
                middle,
                clearance,
                error,
                side,
            )
            PadShape.Kind.CUSTOM -> target.add(customArea(own, size, middle, clearance, error, side))
        }
    }

    private fun customArea(own: PadShape, size: Point, middle: Point, clearance: Int, error: Int, side: ErrorSide): PolygonSet {
        val area = mergedPrimitives(own, size, side).rotated(angle).moved(middle)
        val growth = if (side == ErrorSide.OUTSIDE) clearance + error else clearance
        if (growth == 0) return area
        area.inflate(growth, if (growth > 0) CornerStyle.ROUNDED else CornerStyle.SPIKED, error)
        area.fracture()
        return area
    }

    private fun mergedPrimitives(own: PadShape, size: Point, side: ErrorSide): PolygonSet {
        val merged = if (own.anchor == PadShape.Kind.RECTANGLE) {
            PolygonSet(Rectangle(Point(-(size.x / 2), -(size.y / 2)), size).outline())
        } else {
            PolygonSet().also { it.addCircle(Point.ZERO, size.x / 2, CURVE_ERROR, side) }
        }
        val drawn = PolygonSet()
        primitives(own).forEach { it.addTo(drawn, 0, CURVE_ERROR, side) }
        drawn.simplify()
        if (drawn.isNotEmpty()) {
            merged.add(drawn)
            merged.simplify()
            merged.fracture()
        }
        return merged
    }

    /** The hole grown by [clearance]. */
    fun holeArea(clearance: Int, error: Int, side: ErrorSide): PolygonSet = PolygonSet().also { target ->
        hole?.let { target.addOval(it.segment.a, it.segment.b, it.width + 2 * clearance, error, side) }
    }

    /** Whether [p] is on the copper of [layer] or not further than [accuracy] from it. */
    fun covers(p: Point, accuracy: Int, layer: Layer): Boolean =
        layer in pad.layers && isNear(p, accuracy) && area(layer, 0, CURVE_ERROR, ErrorSide.INSIDE).contains(p, accuracy)

    /** Whether [p] is on the pad, copper or hole, on any layer. */
    fun covers(p: Point, accuracy: Int = 0): Boolean = isNear(p, accuracy) && (
        pad.stack.shapes.keys.any { area(it, 0, CURVE_ERROR, ErrorSide.INSIDE).contains(p, accuracy) } ||
            hole?.collides(p, accuracy) == true
        )

    private fun isNear(p: Point, accuracy: Int): Boolean = sqrt((p - at).squaredLength.toDouble()) <= radius + accuracy.toDouble()

    /** Whether the hole leaves no copper on [layer] of a pad that has none on its wall. */
    fun isEatenByHole(layer: Layer): Boolean {
        val own = pad.stack.shape(layer)
        val drill = pad.stack.drill ?: return false
        if (pad.kind != Pad.Kind.HOLE || !layer.isCopper || own.offset != Point.ZERO) return false
        val size = size(layer)
        return when {
            own.kind == PadShape.Kind.CIRCLE && !drill.isSlot -> drill.size.x >= size.x
            own.kind == PadShape.Kind.OVAL && drill.isSlot -> drill.size.x >= size.x && drill.size.y >= size.y
            else -> false
        }
    }

    private companion object {
        /** Rounded rectangles with less left between their corners are circles. */
        const val LEAST_SIDE = 100
        const val LEAST_SEGMENTS = 16
    }
}
