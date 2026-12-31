package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.CURVE_ERROR
import dittotrace.drawing.Figure
import dittotrace.drawing.box
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.addCircle
import dittotrace.geometry.forgetArcs
import dittotrace.geometry.fracture
import dittotrace.geometry.intersect
import dittotrace.geometry.subtract
import dittotrace.geometry.unite
import dittotrace.model.Uuid
import kotlin.random.Random

/** How areas become one: all of them together, the first without the others, or only what is in all of them. */
enum class Merging { UNION, DIFFERENCE, INTERSECTION }

/** A board where [done] items were taken into what is new on it, and [failed] were not. */
class ShapesChanged(val board: Board, val done: Int, val failed: Int)

/**
 * This board with the rectangles, circles and polygons [shapes] merged into polygons that look as the first of them. Where nothing
 * is left of the first after a difference, the largest is taken for the first. Null where nothing can be merged.
 */
fun Board.withMerged(shapes: List<Int>, merging: Merging, random: Random = Random.Default): ShapesChanged? {
    val areas = shapes.mapNotNull { handle -> (items[handle] as? BoardShape)?.area()?.let { handle to it } }
    if (areas.size < 2) return null
    val merged = merged(areas, merging, random)
    if (merging != Merging.DIFFERENCE || merged.second > 0) return merged.first
    val bySize = areas.sortedByDescending { (handle, _) -> (items[handle] as BoardShape).figure.box().area }
    return merged(bySize, merging, random).first
}

private fun Board.merged(areas: List<Pair<Int, PolygonSet>>, merging: Merging, random: Random): Pair<ShapesChanged, Int> {
    val model = items[areas.first().first] as BoardShape
    val used = arrayListOf(areas.first().first)
    var area = areas.first().second.copy()
    for ((handle, other) in areas.drop(1)) {
        val next = area.copy()
        when (merging) {
            Merging.UNION -> next.unite(other)
            Merging.DIFFERENCE -> next.subtract(other)
            Merging.INTERSECTION -> next.intersect(other)
        }
        // An item that has nothing in common with the others is left out.
        if (merging == Merging.INTERSECTION && next.isEmpty()) continue
        area = next
        used += handle
    }
    area.fracture()
    val board = edited {
        used.forEach(::remove)
        for (polygon in area.polygons) {
            add(model.copy(id = Uuid.random(random), graphic = model.graphic.copy(figure = Figure.Polygon(polygon.outline))))
        }
    }
    return ShapesChanged(board, used.size - 1, areas.size - used.size) to area.polygons.size
}

private fun BoardShape.area(): PolygonSet? {
    val outline: Polyline = when (val figure = figure) {
        is Figure.Polygon -> figure.line.takeIf { it.isClosed }?.copy()
        is Figure.Rectangle -> figure.outline(CURVE_ERROR)
        is Figure.Circle -> return PolygonSet().also {
            it.addCircle(figure.center, figure.radius, CURVE_ERROR, dittotrace.geometry.ErrorSide.INSIDE)
        }
        else -> null
    } ?: return null
    outline.forgetArcs()
    return PolygonSet(outline).takeIf { it.isNotEmpty() }
}
