package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.Constraint
import dittotrace.board.find
import dittotrace.drawing.Figure
import dittotrace.geometry.Arc
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.angleTo
import dittotrace.geometry.chamfer
import dittotrace.geometry.contains
import dittotrace.geometry.corners
import dittotrace.geometry.distanceTo
import dittotrace.geometry.dogbone
import dittotrace.geometry.nearestPoint
import dittotrace.geometry.sharedEnd
import dittotrace.geometry.toList
import dittotrace.model.Table
import dittotrace.model.Uuid
import kotlin.random.Random

/** What is done to the corners between lines. */
sealed interface CornerStyle {
    data class Round(val radius: Int) : CornerStyle

    /** The corner is cut [first] along the one line and [second] along the other. */
    data class Cut(val first: Int, val second: Int = first) : CornerStyle

    /** Room for a round tool of [radius]; with [hasSlots] also where the lines make a corner too narrow for it. */
    data class Dogbone(val radius: Int, val hasSlots: Boolean = false) : CornerStyle
}

/** A board where [done] corners are changed and [failed] could not be. [isNarrow]: a tool does not get into some of its dogbones. */
class CornersChanged(val board: Board, val done: Int, val failed: Int, val isNarrow: Boolean = false)

/** This board with the corners between the lines [shapes] made of [style]. Rectangles and polygons among them become lines. */
fun Board.withCorners(shapes: List<Int>, style: CornerStyle, random: Random = Random.Default): CornersChanged =
    CornerChanger(this, style, random).run(shapes)

/** This board with two lines, or two sides of one, drawn out to where they meet; null where they never do or already have. */
fun Board.withLinesMeeting(first: Int, second: Int): Board? {
    val shapes = listOf(first, second).map { items[it] as BoardShape }
    val lines = shapes.mapNotNull { shape -> (shape.figure as? Figure.Segment)?.let { Segment(it.start, it.end) } }
    if (lines.size < 2 || lines.any { it.isPoint }) return null
    val (a, b) = lines
    val corner = (if (a.crossing(b) == null) a.crossing(b, endless = true) else null) ?: return null
    fun meeting(shape: BoardShape, line: Segment): BoardShape {
        if (line.contains(corner)) return shape
        val isAtStart = corner.distanceTo(line.a) < corner.distanceTo(line.b)
        val figure = if (isAtStart) Figure.Segment(corner, line.b) else Figure.Segment(line.a, corner)
        return shape.copy(graphic = shape.graphic.copy(figure = figure))
    }
    return edited {
        set(first, meeting(shapes[0], a))
        set(second, meeting(shapes[1], b))
    }
}

private class CornerChanger(private val board: Board, private val style: CornerStyle, private val random: Random) {
    private val items: Table.Editor<BoardItem> = board.items.edit()
    private var done = 0
    private var failed = 0
    private var isNarrow = false

    /** The constraints that hold two points together, by the two items. */
    private val joints: Map<Set<Uuid>, Int> by lazy {
        HashMap<Set<Uuid>, Int>().also { found ->
            board.items.forEach { handle, item ->
                if (item is Constraint && item.kind == Constraint.Kind.COINCIDENT && item.members.size == 2) {
                    found[item.members.mapTo(HashSet()) { it.id }] = handle
                }
            }
        }
    }

    fun run(shapes: List<Int>): CornersChanged {
        val lines = shapes.flatMap(::linesOf)
        // Changing a corner never makes a new one, so the corners are known beforehand.
        val byEnd = HashMap<Point, MutableList<Int>>()
        lines.forEachIndexed { i, line -> segment(line)?.run { listOf(a, b).forEach { byEnd.getOrPut(it, ::ArrayList).add(i) } } }
        val pairs = byEnd.values.flatMap { at -> at.indices.flatMap { i -> (i + 1 until at.size).map { at[i] to at[it] } } }
        for ((first, second) in pairs.distinct().sortedWith(compareBy({ it.first }, { it.second }))) change(lines[first], lines[second])
        return CornersChanged(board.copy(items = items.table()), done, failed, isNarrow)
    }

    private fun linesOf(handle: Int): List<Int> {
        val shape = items[handle] as BoardShape
        val corners = when (val figure = shape.figure) {
            is Figure.Segment -> return listOf(handle)
            is Figure.Rectangle -> figure.box.corners()
            is Figure.Polygon -> figure.line.points.toList()
            else -> return emptyList()
        }
        items.remove(handle)
        return corners.indices.map { i -> items.add(shape.piece(Figure.Segment(corners[i], corners[(i + 1) % corners.size]))) }
    }

    private fun BoardShape.piece(figure: Figure) = copy(id = Uuid.random(random), graphic = graphic.copy(figure = figure))

    private fun segment(handle: Int): Segment? =
        ((items.find(handle) as? BoardShape)?.figure as? Figure.Segment)?.let { Segment(it.start, it.end) }?.takeUnless { it.isPoint }

    private fun change(first: Int, second: Int) {
        val a = segment(first) ?: return
        val b = segment(second) ?: return
        val corner = a.sharedEnd(b) ?: return
        val isStraight = a.angleTo(b).isHorizontal
        if (isStraight && style is CornerStyle.Round) return
        val inserted = if (isStraight && style is CornerStyle.Dogbone) null else inserted(a, b)
        if (inserted == null) {
            failed++
            return
        }
        done++
        val shape = items[first] as BoardShape
        val ids = inserted.figures.map { figure -> shape.piece(figure).also { items.add(it) }.id }
        val ends = listOf(first to a, second to b).zip(listOf(inserted.first, inserted.second)) { (handle, line), to ->
            end(handle, line, corner, to)
        }
        val (atFirst, atSecond) = ends
        if (atFirst == null || atSecond == null) return
        val (heldFirst, heldSecond) = inserted.holds.map { (piece, anchor) -> Constraint.Member(ids[piece], anchor) }
        splitJoint(atFirst, atSecond, heldFirst, heldSecond)
    }

    /** Lets the end of the line that is at [corner] be at [to]. Null where nothing is left of the line. */
    private fun end(handle: Int, line: Segment, corner: Point, to: Point): Constraint.Member? {
        val shape = items[handle] as BoardShape
        val isAtStart = line.a == corner
        val figure = if (isAtStart) Figure.Segment(to, line.b) else Figure.Segment(line.a, to)
        if (figure.start == figure.end) {
            items.remove(handle)
            return null
        }
        items[handle] = shape.copy(graphic = shape.graphic.copy(figure = figure))
        return Constraint.Member(shape.id, if (isAtStart) Constraint.Anchor.START else Constraint.Anchor.END)
    }

    /** What held the two lines together holds each of them to what is between them now. */
    private fun splitJoint(
        first: Constraint.Member,
        second: Constraint.Member,
        heldFirst: Constraint.Member,
        heldSecond: Constraint.Member,
    ) {
        val handle = joints[setOf(first.id, second.id)] ?: return
        val joint = items[handle] as Constraint
        items[handle] = joint.copy(members = listOf(first, heldFirst))
        items.add(joint.copy(id = Uuid.random(random), members = listOf(second, heldSecond)))
    }

    /**
     * What is put into a corner. The lines end at [first] and [second] then, and are held by the anchors of the [figures] that
     * [holds] names.
     */
    private class Inserted(val figures: List<Figure>, val first: Point, val second: Point, val holds: List<Pair<Int, Constraint.Anchor>>)

    private fun inserted(a: Segment, b: Segment): Inserted? = when (style) {
        is CornerStyle.Round -> Arc.fillet(a, b, style.radius)?.takeIf { it.touches(a, b) }
            ?.let { arc -> arc.figure().let { Inserted(listOf(it), arc.start, arc.end, it.holds(0, arc)) } }
        is CornerStyle.Cut -> chamfer(a, b, style.first, style.second)?.piece?.let {
            val ends = listOf(0 to Constraint.Anchor.START, 0 to Constraint.Anchor.END)
            Inserted(listOf(Figure.Segment(it.a, it.b)), it.a, it.b, ends)
        }
        is CornerStyle.Dogbone -> dogbone(a, b, style.radius, style.hasSlots)?.let { bone ->
            isNarrow = isNarrow || bone.isNarrow
            val arc = bone.cut.piece
            val corner = checkNotNull(a.sharedEnd(b))
            // A line that is used up ends at its far end.
            val first = bone.cut.first?.b ?: a.farFrom(corner)
            val second = bone.cut.second?.b ?: b.farFrom(corner)
            val figure = arc.figure()
            val slots = listOf(arc.start to first, arc.end to second).map { (from, to) -> Figure.Segment(from, to).takeIf { from != to } }
            val figures = listOf(figure) + slots.filterNotNull()
            val holds = figure.holds(0, arc).zip(slots) { onArc, slot ->
                if (slot == null) onArc else figures.indexOf(slot) to Constraint.Anchor.END
            }
            Inserted(figures, first, second, holds)
        }
    }

    private fun Segment.farFrom(corner: Point): Point = if (a == corner) b else a

    /** The anchors that the start and the end of [arc] are at. */
    private fun Figure.holds(piece: Int, arc: Arc): List<Pair<Int, Constraint.Anchor>> {
        val anchors = listOf(piece to Constraint.Anchor.START, piece to Constraint.Anchor.END)
        return if ((this as? Figure.Arc)?.start == arc.start) anchors else anchors.reversed()
    }
}

/** An arc that is not this near to a line is not on it. */
private const val NEAR = 4

/** Whether this arc between two lines that it carries on starts on [first] and ends on [second]. */
internal fun Arc.touches(first: Segment, second: Segment): Boolean =
    first.nearestPoint(start).distanceTo(start) < NEAR && second.nearestPoint(end).distanceTo(end) < NEAR
