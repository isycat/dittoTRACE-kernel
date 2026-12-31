package dittotrace.board.view

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.Pad
import dittotrace.board.PlacedPad
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.first
import dittotrace.geometry.forgetArcs
import dittotrace.geometry.fracture
import dittotrace.geometry.intersect
import dittotrace.geometry.simplify
import dittotrace.geometry.subtract
import dittotrace.model.Layer

/** What is wrong with the edge of a board, and the items it is between. */
data class EdgeFault(val kind: OutlineFault.Kind, val first: ItemKey?, val second: ItemKey?, val at: Point)

/** The area of a board within its edge. Holes that footprints draw on the layer of the edge are cut out of it. */
class BoardOutline(val area: PolygonSet, val faults: List<EdgeFault>, val isWhole: Boolean) {
    companion object {
        /** The outline of [board] with curves at most [error] off. Holes without plating are cut out too with [withHoles]. */
        fun of(board: Board, error: Int = FINE_ERROR, keepsArcs: Boolean = false, withHoles: Boolean = false): BoardOutline {
            val edges = Edges(error, keepsArcs)
            val footprints = ArrayList<Footprint>()
            board.items.forEach { handle, item ->
                if (item is BoardShape && item.isEdge) edges.add(ItemKey(handle), item)
                if (item is Footprint) {
                    footprints += item
                    edges.add(handle, item)
                }
            }
            val lines = edges.lines
            val cutouts = edges.cutouts
            if (lines.isEmpty()) return BoardOutline(PolygonSet(), emptyList(), cutouts.isNotEmpty())
            val outlines = outlinesOf(lines.map { it.graphic }, error, REACH, keepsArcs)
            val area = outlines.area
            if (keepsArcs) {
                for (hole in cutouts.polygons) {
                    val around = area.polygons.indexOfFirst { it.outline.contains(hole.outline.first()) }
                    if (around >= 0) area.addHole(hole.outline, around)
                }
            } else if (cutouts.isNotEmpty()) {
                cutouts.simplify()
                area.subtract(cutouts)
            }
            if (withHoles) cutHoles(footprints, area, error)
            if (!keepsArcs) area.simplify()
            val faults = outlines.faults.map { EdgeFault(it.kind, edges.keys.getOrNull(it.first), edges.keys.getOrNull(it.second), it.at) }
            return BoardOutline(area, faults, outlines.isWhole)
        }

        private fun cutHoles(footprints: List<Footprint>, area: PolygonSet, error: Int) {
            val holes = PolygonSet()
            for (footprint in footprints) {
                for (pad in footprint.placed.pads) if (pad.pad.kind == Pad.Kind.HOLE) holes.add(pad.holeArea(0, error, ErrorSide.INSIDE))
            }
            if (holes.isEmpty()) return
            holes.simplify()
            area.subtract(holes)
        }

        /** How far apart the ends of lines may be that count as joined. */
        const val REACH: Int = 10_000
    }
}

/** Collects the lines of the edge of a board, with the [keys] of what they belong to, and the [cutouts] that footprints make. */
private class Edges(private val error: Int, private val keepsArcs: Boolean) {
    val lines = ArrayList<BoardShape>()
    val keys = ArrayList<ItemKey>()
    val cutouts = PolygonSet()

    fun add(key: ItemKey, line: BoardShape) {
        lines += line
        keys += key
    }

    /** The lines of a footprint are cutouts where they are closed and have some of its copper outside. */
    fun add(handle: Int, footprint: Footprint) {
        val own = footprint.drawings.indices.filter { i -> (footprint.drawings[i] as? BoardShape)?.isEdge == true }
        if (own.isEmpty()) return
        val placed = own.map { footprint.placed.drawings[it] as BoardShape }
        val cut = outlinesOf(placed.map { it.graphic }, error, BoardOutline.REACH, keepsArcs)
        if (cut.isWhole && (cut.area.outlineCount > 1 || footprint.placed.pads.any { hasCopperOutside(it, cut.area) })) {
            cutouts.add(cut.area)
        } else {
            own.forEachIndexed { k, i -> add(ItemKey(handle, ItemKey.Part.DRAWING, i), placed[k]) }
        }
    }

    private fun hasCopperOutside(pad: PlacedPad, area: PolygonSet): Boolean = pad.pad.stack.shapes.keys.any { layer ->
        val copper = pad.area(layer, 0, FINE_ERROR, ErrorSide.INSIDE)
        copper.forgetArcs()
        copper.intersect(area.copy().also { it.forgetArcs() })
        copper.isEmpty()
    }
}

private val BoardShape.isEdge: Boolean get() = layer == Layer.EDGE_CUTS
