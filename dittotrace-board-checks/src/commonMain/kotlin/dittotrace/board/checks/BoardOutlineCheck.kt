package dittotrace.board.checks

import dittotrace.board.BoardShape
import dittotrace.board.rules.BoardCheck
import dittotrace.board.view.BoardOutline
import dittotrace.board.view.DrawnItem
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.OutlineFault
import dittotrace.board.view.PlacedItem
import dittotrace.board.view.crossingOutlines
import dittotrace.drawing.Figure
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.intersection
import dittotrace.geometry.nearestPoints
import dittotrace.model.Layer

/** An edge of the board that does not close, crosses itself or is not there. */
internal object BoardOutlineCheck : BoardWideCheck() {
    override val finds = listOf(BoardCheck.INVALID_OUTLINE)

    override fun isTouchedBy(item: PlacedItem): Boolean = item.isEdge || (item is FootprintItem && item.parts.any { it.isEdge })

    /** Where there is no edge the fault is reported in the middle of the board, which any edit can move. */
    override fun isOutdated(scope: CheckScope, older: CheckScope): Boolean = edgesOf(scope).isEmpty()

    override fun check(desk: Desk) {
        val scope = desk.scope
        val edges = edgesOf(scope)
        if (edges.isEmpty()) {
            val detail = "no edges found on Edge.Cuts layer"
            desk.report(BoardCheck.INVALID_OUTLINE, emptyList(), Place(scope.view.box.center), Layer.EDGE_CUTS, detail)
            return
        }
        for (edge in edges) checkSize(edge, desk)
        val graphics = edges.map { (it.item as BoardShape).graphic }
        for (fault in crossingOutlines(graphics, scope.settings.maxError, BoardOutline.REACH)) {
            report("self-intersecting", listOf(edges[fault.first], edges[fault.second]), fault.at, desk)
        }
        for (fault in BoardOutline.of(scope.board, ERROR).faults) {
            val detail = if (fault.kind == OutlineFault.Kind.CROSSING) "self-intersecting" else "not a closed shape"
            report(detail, listOfNotNull(fault.first, fault.second).distinct().mapNotNull { scope.view[it] }, fault.at, desk)
        }
    }

    private val PlacedItem.isEdge: Boolean get() = item is BoardShape && Layer.EDGE_CUTS in layers

    private fun edgesOf(scope: CheckScope): List<PlacedItem> = buildList {
        scope.view.forEach(Layer.EDGE_CUTS, scope.view.box) { if (it.isEdge) add(it) }
        sortBy { it.key }
    }

    private fun checkSize(edge: PlacedItem, desk: Desk) {
        fun report(at: Point, detail: String) = desk.report(BoardCheck.INVALID_OUTLINE, listOf(edge), Place(at), Layer.EDGE_CUTS, detail)
        when (val figure = (edge.item as BoardShape).graphic.figure) {
            is Figure.Rectangle -> (figure.end - figure.start).length.let {
                if (it <= LEAST) report(figure.start, "rectangle has null or very small size: $it nm")
            }
            is Figure.Circle -> if (figure.radius <= LEAST) {
                report(figure.center, "circle has null or very small radius: ${figure.radius} nm")
            }
            is Figure.Segment -> (figure.end - figure.start).length.let {
                if (it <= LEAST) report(figure.start, "segment has null or very small length: $it nm")
            }
            is Figure.Arc -> ((figure.mid - figure.start).length + (figure.end - figure.mid).length).let {
                if (it <= LEAST) report(figure.start, "arc has null or very small size: $it nm")
            }
            is Figure.Ellipse -> if (minOf(figure.majorRadius, figure.minorRadius) <= LEAST) {
                report(
                    figure.center,
                    "ellipse has null or very small radii: major=${figure.majorRadius} nm, minor=${figure.minorRadius} nm",
                )
            }
            else -> Unit
        }
    }

    /** Reports what is wrong with one or two [edges], between them or where their boxes overlap. */
    private fun report(detail: String, edges: List<PlacedItem>, at: Point, desk: Desk) {
        var place = Place(at)
        var gap: Int? = null
        if (edges.size == 2) {
            val (a, b) = edges.map { (it as DrawnItem).form.shape }
            val overlap = a.box.intersection(b.box)
            val nearest = if (overlap.width > 0 && overlap.height > 0) null else a.nearestPoints(b)
            if (nearest != null) {
                gap = (nearest.second - nearest.first).length
                place = Place(Segment(nearest.first, nearest.second).center, Violation.Span(nearest.first, nearest.second))
            } else if (overlap.width > 0 && overlap.height > 0) {
                place = Place(overlap.center)
            }
        }
        val message = "${BoardCheck.INVALID_OUTLINE.title} ($detail)" + if (gap == null) "" else " (gap ${measure(gap)})"
        desk.report(BoardCheck.INVALID_OUTLINE, edges, place, Layer.EDGE_CUTS, message = message)
    }

    /** What is not larger than this counts as nothing. */
    private const val LEAST = 1_000

    /** How far curves may be off. */
    private const val ERROR = 50_000
}
