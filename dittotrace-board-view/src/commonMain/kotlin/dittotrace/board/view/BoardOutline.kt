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
            val lines = ArrayList<BoardShape>()
            val keys = ArrayList<ItemKey>()
            val cutouts = PolygonSet()
            val footprints = ArrayList<Footprint>()
            board.items.forEach { handle, item ->
                if (item is BoardShape && item.layer == Layer.EDGE_CUTS) {
                    lines += item
                    keys += ItemKey(handle)
                }
                if (item !is Footprint) return@forEach
                footprints += item
                val own = item.drawings.indices.filter { i -> item.drawings[i].let { it is BoardShape && it.layer == Layer.EDGE_CUTS } }
                if (own.isEmpty()) return@forEach
                val placed = own.map { item.placed.drawings[it] as BoardShape }
                val cut = outlinesOf(placed.map { it.graphic }, error, REACH, keepsArcs)
                if (cut.isWhole && (cut.area.outlineCount > 1 || item.placed.pads.any { hasCopperOutside(it, cut.area) })) {
                    cutouts.add(cut.area)
                } else {
                    lines += placed
                    own.mapTo(keys) { ItemKey(handle, ItemKey.Part.DRAWING, it) }
                }
            }
            if (lines.isEmpty()) return BoardOutline(PolygonSet(), emptyList(), cutouts.isNotEmpty())
            val outlines = outlinesOf(lines.map { it.graphic }, error, REACH, keepsArcs)
            val area = outlines.area
            if (keepsArcs) {
                cutouts.polygons.forEach { hole ->
                    area.polygons.indexOfFirst { it.outline.contains(hole.outline.first()) }.let {
                        if (it >=
                            0
                        ) {
                            area.addHole(hole.outline, it)
                        }
                    }
                }
            } else if (cutouts.isNotEmpty()) {
                cutouts.simplify()
                area.subtract(cutouts)
            }
            if (withHoles) cutHoles(footprints, area, error)
            if (!keepsArcs) area.simplify()
            val faults = outlines.faults.map { EdgeFault(it.kind, keys.getOrNull(it.first), keys.getOrNull(it.second), it.at) }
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

        private fun hasCopperOutside(pad: PlacedPad, area: PolygonSet): Boolean = pad.pad.stack.shapes.keys.any { layer ->
            val copper = pad.area(layer, 0, FINE_ERROR, ErrorSide.INSIDE)
            copper.forgetArcs()
            copper.intersect(area.copy().also { it.forgetArcs() })
            copper.isEmpty()
        }

        /** How far apart the ends of lines may be that count as joined. */
        private const val REACH = 10_000
    }
}
