package dittotrace.drawing.files

import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.Graphic
import dittotrace.drawing.Stroke
import dittotrace.geometry.Bezier
import dittotrace.geometry.Point
import dittotrace.geometry.PointList
import dittotrace.geometry.Polygon
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.contains
import dittotrace.geometry.fracture
import dittotrace.geometry.rounded
import dittotrace.geometry.simplify
import dittotrace.geometry.subtract
import dittotrace.geometry.unite
import dittotrace.maths.rounded
import kotlin.math.abs
import kotlin.math.max

/** A shape of a drawing, and the layer or group of the drawing that it is on. */
data class DrawnShape(val graphic: Graphic, val layer: String = "")

/** The shapes of a drawing about its own origin, with y down, and what could not be read, in words. */
class ReadDrawing(val shapes: List<DrawnShape>, val notices: List<String> = emptyList()) {
    val layers: List<String> get() = shapes.map { it.layer }.distinct()
}

/** How a drawing is taken over. */
data class DrawingUse(
    /** How many units of the design a millimetre is: a million on a board, and ten thousand on a schematic. */
    val unitsPerMillimetre: Int = 1_000_000,

    /** Whether shapes come as the lines about them only, as for the edge of a board, and not filled and as wide as they are drawn. */
    val isOutline: Boolean = true,

    /** The width of lines that have none. */
    val lineWidth: Int = 0,
    val scale: Double = 1.0,
) {
    internal val unit: Double get() = unitsPerMillimetre * scale
}

/** Makes the shapes of a design from contours that are in its units. */
internal class ShapeMaker(private val use: DrawingUse) {
    val isOutline: Boolean get() = use.isOutline
    val shapes = ArrayList<DrawnShape>()
    private val skipped = LinkedHashMap<String, Int>()
    private val accuracy = max(1.0, use.unitsPerMillimetre * ACCURACY)

    val notices: List<String> get() = skipped.map { (what, count) -> "$what ($count) could not be read." }

    fun skip(what: String) {
        skipped[what] = (skipped[what] ?: 0) + 1
    }

    fun drawing(more: List<String> = emptyList()) = ReadDrawing(shapes, more + notices)

    /** Lines along [contour], [width] wide. */
    fun lines(contour: Contour, layer: String, width: Double? = null) {
        val stroke = Stroke(if (use.isOutline || width == null) use.lineWidth else width.rounded())
        figures(contour).mapTo(shapes) { DrawnShape(Graphic(it, stroke), layer) }
    }

    /** What is inside of [contours]. Where one is in another it is a hole, unless both go the same way round and [isEvenOdd] is not set. */
    fun area(contours: List<Contour>, layer: String, isEvenOdd: Boolean) {
        val filled = filled(contours.map(::flat).filter { it.points.size > 2 }, isEvenOdd)
        areas(filled, layer)
    }

    fun areas(filled: PolygonSet, layer: String) {
        filled.fracture()
        filled.polygons.mapTo(shapes) { polygon ->
            DrawnShape(Graphic(Figure.Polygon(polygon.outline), Stroke(0), Fill(Fill.Kind.OUTLINE)), layer)
        }
    }

    private fun filled(outlines: List<Polyline>, isEvenOdd: Boolean): PolygonSet {
        val result = PolygonSet()
        val sorted = outlines.filter { it.signedArea != 0.0 }.sortedByDescending { abs(it.signedArea) }
        for ((i, outline) in sorted.withIndex()) {
            val around = sorted.subList(0, i).filter { it.contains(outline.points[0]) }
            val turns = (around + outline).sumOf { if (isEvenOdd || it.signedArea > 0) 1L else -1L }
            val isInside = if (isEvenOdd) turns % 2 != 0L else turns != 0L
            val own = PolygonSet(mutableListOf(Polygon(outline.copy())))
            if (isInside) result.unite(own) else result.subtract(own)
        }
        return result
    }

    private fun flat(contour: Contour): Polyline {
        val points = PointList()
        fun add(curve: Bezier) = curve.toPoints(accuracy).forEach { points.add(it.rounded()) }
        for (piece in contour.pieces) {
            when (piece) {
                is Piece.Straight -> {
                    points.add(piece.start.rounded())
                    points.add(piece.end.rounded())
                }
                is Piece.Curved -> add(piece.curve)
                is Piece.Round -> piece.curves().forEach(::add)
            }
        }
        return Polyline(points, closed = true).also { it.simplify() }
    }

    private fun figures(contour: Contour): List<Figure> {
        val pieces = contour.pieces
        if (pieces.isEmpty()) return emptyList()
        if (pieces.size > 1 && pieces.all { it is Piece.Straight }) return listOf(polygon(contour))
        val figures = ArrayList<Figure>()
        val first = pieces[0].start.rounded()
        var from = first
        for ((i, piece) in pieces.withIndex()) {
            // Each piece starts exactly where the one before it ends.
            val to = if (contour.isClosed && i == pieces.lastIndex) first else piece.end.rounded()
            add(piece, from, to, figures)
            from = to
        }
        return figures
    }

    private fun polygon(contour: Contour): Figure {
        val points = PointList()
        points.add(contour.pieces[0].start.rounded())
        contour.pieces.forEach { points.add(it.end.rounded()) }
        return Figure.Polygon(Polyline(points, contour.isClosed))
    }

    private fun add(piece: Piece, from: Point, to: Point, figures: MutableList<Figure>) {
        when (piece) {
            is Piece.Straight -> if (from != to) figures += Figure.Segment(from, to)
            is Piece.Curved -> figures += bezier(piece.curve, from, to)
            is Piece.Round -> when {
                !piece.isCircular -> {
                    val curves = piece.curves()
                    curves.mapIndexedTo(figures) { i, curve ->
                        bezier(curve, if (i == 0) from else curve.start.rounded(), if (i == curves.lastIndex) to else curve.end.rounded())
                    }
                }
                piece.isWhole -> figures += Figure.Circle(piece.center.rounded(), piece.x.length.rounded())
                from != to -> figures += arc(piece, from, to)
            }
        }
    }

    private fun arc(piece: Piece.Round, from: Point, to: Point): Figure {
        val mid = piece.at(piece.from + piece.sweep / 2).rounded()
        val isStraight = mid == from || mid == to || (mid - from).cross(to - from) == 0L
        return if (isStraight) Figure.Segment(from, to) else Figure.Arc.through(from, mid, to).copy(center = piece.center.rounded())
    }

    private fun bezier(curve: Bezier, from: Point, to: Point) =
        Figure.Bezier(from, curve.firstControl.rounded(), curve.secondControl.rounded(), to)

    private companion object {
        /** How far filled shapes may be off, in millimetres. */
        const val ACCURACY = 0.002
    }
}
