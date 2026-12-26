package dittotrace.board.tables

import dittotrace.board.DrillMap
import dittotrace.board.DrillMark
import dittotrace.board.DrillSpan
import dittotrace.board.ItemKey
import dittotrace.board.rules.BoardFacts
import dittotrace.drawing.Figure
import dittotrace.drawing.HorizontalAlign
import dittotrace.drawing.TextFormat
import dittotrace.drawing.VerticalAlign
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.rotated
import dittotrace.maths.rounded
import dittotrace.syntax.formatPlaces

/** How many shapes there are for marks that are easy to tell apart. */
const val MARK_SHAPES: Int = 12

/** The mark of a hole as a drill map shows it: lines, or a [text] about [at] written like [format]. */
class PlacedMark(
    /** The via or pad with the hole. */
    val key: ItemKey,
    val at: Point,
    val figures: List<Figure>,
    val text: String,
    val format: TextFormat,
    /** The slot that is outlined with the mark; null for a round hole. */
    val slot: ThickSegment?,
)

/** The marks that [map] shows, each by its hole and moved as the map is, drawn with a pen as wide as the board says for them. */
fun BoardFacts.marks(map: DrillMap): List<PlacedMark> {
    val holes = machinedHoles(this)
    val symbols = drillSymbols(holes)
    val pen = symbols.lineWidth
    val format = TextFormat(
        Point(map.markSize, map.markSize),
        thickness = pen,
        horizontal = HorizontalAlign.CENTER,
        vertical = VerticalAlign.CENTER,
    )
    return holes.filter { map.span?.fits(it.span) != false }.map { hole ->
        val at = hole.at + map.offset
        val sign = symbols.marks[hole.groupKey(symbols)]?.sign
        val figures = if (sign is DrillMark.Shape) markFigures(sign.number, at, map.markSize / 2) else emptyList()
        val text = when (sign) {
            is DrillMark.Letter -> sign.text
            is DrillMark.SizeText -> formatPlaces(hole.diameter / NANOMETRES, 2)
            else -> ""
        }
        val cross = if (map.hasGuideCross) cross(at, map.markSize) else emptyList()
        PlacedMark(hole.key, at, figures + cross, text, format, if (map.outlinesSlots && hole.isSlot) hole.way(at) else null)
    }
}

/** Whether both are the same way of the drill. What a span says of plating is about files. */
private fun DrillSpan.fits(other: DrillSpan): Boolean = first == other.first && last == other.last && isBackDrill == other.isBackDrill

private fun MachinedHole.way(at: Point): ThickSegment {
    val half = if (size.x < size.y) Point(0, (size.y - size.x) / 2) else Point((size.x - size.y) / 2, 0)
    return ThickSegment(Segment((at + half).rotated(at, angle), (at - half).rotated(at, angle)), diameter)
}

private fun cross(at: Point, reach: Int): List<Figure> = listOf(line(at, reach, 0), line(at, 0, reach))

private fun line(at: Point, x: Int, y: Int): Figure = Figure.Segment(at - Point(x, y), at + Point(x, y))

/** The shape [number] of the marks about [at], as far as [reach] from it. */
fun markFigures(number: Int, at: Point, reach: Int): List<Figure> {
    val half = (reach / HALF_SQUARE).rounded()
    fun closed(corners: List<Point>): Figure = Figure.Polygon(Polyline(corners.map { at + it }, closed = true))
    return SHAPES.getOrElse(number) { "x" }.flatMap { part ->
        when (part) {
            'x' -> listOf(line(at, reach, reach), line(at, -reach, reach))
            '+' -> listOf(line(at, 0, reach), line(at, reach, 0))
            'o' -> listOf(Figure.Circle(at, at + Point(reach, 0)))
            's' -> listOf(closed(listOf(Point(half, half), Point(half, -half), Point(-half, -half), Point(-half, half))))
            else -> listOf(closed(listOf(Point(0, reach), Point(reach, 0), Point(0, -reach), Point(-reach, 0))))
        }
    }
}

/** The parts of each shape: a saltire, a cross, a ring, a square and a diamond. */
private val SHAPES = listOf("x", "o", "+", "s", "d", "xo", "x+", "xd", "o+", "os", "+s", "xos")

private const val HALF_SQUARE = 1.4142
private const val NANOMETRES = 1e6
