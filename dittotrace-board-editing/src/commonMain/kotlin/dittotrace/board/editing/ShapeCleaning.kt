package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.tieGroups
import dittotrace.drawing.Figure
import dittotrace.drawing.Fill
import dittotrace.drawing.Graphic
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import kotlin.math.abs
import kotlin.random.Random

/** Points that are nearer to each other than this along both axes are taken to be the same. */
private const val SAME = 500

/** This board without shapes that have no size and those that are drawn twice, of which the first stays. */
fun Board.withoutUselessShapes(): Pair<Board, List<Cleaned>> {
    val shapes = shapes()
    val (points, others) = shapes.partition { it.second.figure.isNothing() }
    val done = points.mapTo(ArrayList()) { Cleaned(Cleaned.Kind.POINT_SHAPE, listOf(it.first)) }
    val kept = HashMap<Any, MutableList<Pair<Int, List<Point>>>>()
    for ((handle, shape) in others) {
        val corners = shape.figure.corners() ?: continue
        val first = corners.first()
        val kind = listOf(shape.figure::class, shape.layer, shape.graphic.stroke.width, shape.figure.measures())
        fun near(dx: Int, dy: Int) = kind to Point(first.x.floorDiv(SAME) + dx, first.y.floorDiv(SAME) + dy)
        val twin = (-1..1).firstNotNullOfOrNull { dx ->
            (-1..1).firstNotNullOfOrNull { dy -> kept[near(dx, dy)]?.firstOrNull { (_, other) -> corners.areNear(other) } }
        }
        if (twin == null) {
            kept.getOrPut(near(0, 0)) { ArrayList(1) } += handle to corners
        } else {
            done += Cleaned(Cleaned.Kind.DUPLICATE_SHAPE, listOf(handle, twin.first))
        }
    }
    if (done.isEmpty()) return this to done
    return edited { done.forEach { remove(it.items.first()) } } to done
}

private fun Board.shapes(): List<Pair<Int, BoardShape>> = buildList {
    items.forEach { handle, item -> if (item is BoardShape) add(handle to item) }
}

private fun isNear(a: Point, b: Point): Boolean = abs(a.x - b.x) < SAME && abs(a.y - b.y) < SAME

private fun List<Point>.areNear(others: List<Point>): Boolean = size == others.size && indices.all { isNear(this[it], others[it]) }

private fun Figure.isNothing(): Boolean = when (this) {
    is Figure.Segment -> isNear(start, end)
    is Figure.Rectangle -> isNear(start, end)
    is Figure.Arc -> isNear(start, end)
    is Figure.Circle -> center == edge
    is Figure.Ellipse -> majorRadius == 0 || minorRadius == 0
    is Figure.Polygon -> line.size == 0
    is Figure.Bezier -> isNear(start, end) && isNear(start, startControl) && isNear(end, endControl)
}

/** The points that say where a figure is. Null for polygons, which are never taken for each other. */
private fun Figure.corners(): List<Point>? = when (this) {
    is Figure.Segment -> listOf(minOf(start, end), maxOf(start, end))
    is Figure.Rectangle -> listOf(start, end)
    is Figure.Circle -> listOf(center)
    is Figure.Arc -> listOf(center, start, end)
    is Figure.Ellipse -> listOf(center)
    is Figure.Bezier -> listOf(start, startControl, endControl, end)
    is Figure.Polygon -> null
}

/** What else has to be equal in figures that are the same. */
private fun Figure.measures(): Any? = when (this) {
    is Figure.Circle -> radius
    is Figure.Ellipse -> copy(center = Point.ZERO)
    is Figure.Rectangle -> cornerRadius
    else -> null
}

/** A level or upright line, which can be a side of a rectangle. */
private class Side(val handle: Int, val shape: BoardShape, line: Figure.Segment) {
    val start = minOf(line.start.x, line.end.x).let { Point(it, minOf(line.start.y, line.end.y)) }
    val end = Point(maxOf(line.start.x, line.end.x), maxOf(line.start.y, line.end.y))
    val isUpright = start.x == end.x

    /** What is the same for all sides that start at [start] and could be of one rectangle with this one. */
    fun key(start: Point, isUpright: Boolean) = listOf(start, isUpright, shape.layer, shape.graphic.stroke.width)
}

private class Sides(private val all: List<Side>) {
    private val byStart = all.groupBy { it.key(it.start, it.isUpright) }
    private val used = HashSet<Int>()

    private fun like(side: Side, start: Point, isUpright: Boolean) =
        byStart[side.key(start, isUpright)].orEmpty().filter { it.handle !in used }

    /** The lines that make up a rectangle: its top, left, right and bottom. */
    fun rectangles(): List<List<Side>> = all.mapNotNull { top ->
        if (top.isUpright || top.handle in used) return@mapNotNull null
        val rectangle = like(top, top.start, true).firstNotNullOfOrNull { left ->
            like(top, left.end, false).firstOrNull { it.end.x == top.end.x }?.let { bottom ->
                like(top, top.end, true).firstOrNull { it.end == bottom.end }?.let { listOf(top, left, it, bottom) }
            }
        }
        rectangle?.forEach { used += it.handle }
        rectangle
    }
}

/** This board with each four lines that are the sides of a rectangle as one. */
fun Board.withRectanglesMerged(random: Random): Pair<Board, List<Cleaned>> {
    val sides = shapes().mapNotNull { (handle, shape) ->
        val line = shape.figure as? Figure.Segment
        val isSide = line != null && !line.isNothing() && (line.start.x == line.end.x || line.start.y == line.end.y)
        if (isSide) Side(handle, shape, line) else null
    }
    val rectangles = Sides(sides).rectangles()
    if (rectangles.isEmpty()) return this to emptyList()
    val merged = edited {
        for (sides in rectangles) for (side in sides) remove(side.handle)
        for (sides in rectangles) {
            val shape = sides.first().shape
            val figure = Figure.Rectangle(sides.first().start, sides.last().end)
            add(shape.copy(id = Uuid.random(random), graphic = Graphic(figure, shape.graphic.stroke, Fill())))
        }
    }
    return merged to rectangles.map { sides -> Cleaned(Cleaned.Kind.LINES_TO_RECTANGLE, sides.map { it.handle }) }
}

/** This footprint with the shapes that touch its pads taken into them, but for pads that join nets, and the ids of the shapes by pad. */
fun Footprint.withPadsRecombined(): Pair<Footprint, Map<Uuid, List<Uuid>>> {
    val tied = tieGroups().keys
    val taken = LinkedHashMap<Uuid, List<Uuid>>()
    val now = pads.foldIndexed(this) { index, footprint, pad ->
        if (pad.number in tied) return@foldIndexed footprint
        val (next, shapes) = footprint.withPadRecombined(index)
        if (shapes.isNotEmpty()) taken[pad.id] = shapes
        next
    }
    return now to taken
}
