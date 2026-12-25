package dittotrace.board.editing

import dittotrace.board.Board
import dittotrace.board.BoardShape
import dittotrace.drawing.Figure
import dittotrace.geometry.Angle
import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.angleTo
import dittotrace.geometry.squaredDistanceTo

/**
 * This board with those of [shapes] that are open lines, arcs or curves joined where their ends are nearer than [reach]. Lines that
 * make a corner go on to where they meet, others take over the end of an arc or curve, and two of a kind meet halfway.
 */
fun Board.withShapesJoined(shapes: List<Int>, reach: Int): Board {
    val joiner = ShapeJoiner(shapes.associateWith { (items[it] as? BoardShape)?.figure }.filterValues { it?.isOpen == true }, reach)
    val changed = joiner.join()
    if (changed.isEmpty()) return this
    return edited {
        for ((handle, figure) in changed) {
            val shape = get(handle) as BoardShape
            set(handle, shape.copy(graphic = shape.graphic.copy(figure = figure)))
        }
    }
}

private val Figure.isOpen: Boolean get() = this is Figure.Segment || this is Figure.Arc || this is Figure.Bezier

private class ShapeJoiner(shapes: Map<Int, Figure?>, private val reach: Int) {
    private class End(val shape: Int, val isStart: Boolean, val at: Point)

    private val before = shapes.mapValues { checkNotNull(it.value) }
    private val figures = before.toMutableMap()
    private val joined = HashSet<Int>()

    /** The ends by the square of the size of [reach] they are in. */
    private val ends: Map<Pair<Int, Int>, List<End>> =
        before.flatMap { (shape, figure) -> listOf(true, false).map { End(shape, it, figure.end(it)) } }
            .groupBy { square(it.at) }

    private fun square(p: Point) = p.x.floorDiv(reach) to p.y.floorDiv(reach)

    fun join(): Map<Int, Figure> {
        for ((shape, figure) in before) {
            if (shape in joined) continue
            val distances = listOf(true, false).map { isStart -> nearest(shape, isStart)?.second ?: Long.MAX_VALUE }
            // The nearer end first, so that a chain is not begun at a doubtful gap.
            val beginsAtStart = distances[0] < distances[1]
            for (isStart in listOf(beginsAtStart, !beginsAtStart)) walk(shape, isStart)
        }
        return figures.filter { (shape, figure) -> figure != before[shape] }
    }

    private fun walk(first: Int, fromStart: Boolean) {
        var shape = first
        var isStart = fromStart
        while (true) {
            val at = figures.getValue(shape).end(isStart)
            val next = nearest(shape, isStart)?.first ?: return
            connect(shape, next)
            val figure = figures.getValue(next)
            isStart = figure.end(true).squaredDistanceTo(at) >= figure.end(false).squaredDistanceTo(at)
            shape = next
            joined += next
        }
    }

    /**
     * The other shape with the end nearest to that end of [shape], and the squared distance. Null where that is too far away, joined
     * already, or farther than the other end of [shape] itself.
     */
    private fun nearest(shape: Int, isStart: Boolean): Pair<Int, Long>? {
        val p = figures.getValue(shape).end(isStart)
        val (column, row) = square(p)
        val near = (column - 1..column + 1).flatMap { x -> (row - 1..row + 1).flatMap { y -> ends[x to y].orEmpty() } }
        val end = near.filter { it.shape != shape || it.isStart != isStart }
            .minWithOrNull(compareBy({ it.at.squaredDistanceTo(p) }, { it.shape in joined }, { it.shape == shape }, { it.shape }))
            ?: return null
        val distance = end.at.squaredDistanceTo(p)
        return if (end.shape == shape || end.shape in joined || distance >= reach.toLong() * reach) null else end.shape to distance
    }

    private fun connect(first: Int, second: Int) {
        val one = figures.getValue(first)
        val other = figures.getValue(second)
        val sides = listOf(true, false)
        val (isStart, isOtherStart) = sides.flatMap { a -> sides.map { b -> a to b } }
            .minBy { (a, b) -> one.end(a).squaredDistanceTo(other.end(b)) }
        val a = one.end(isStart)
        val b = other.end(isOtherStart)
        val place = when {
            one is Figure.Segment && other is Figure.Segment -> meeting(one, other) ?: halfway(a, b).takeIf { (a - b).length <= WELD }
                ?: return
            one.stiffness > other.stiffness -> a
            one.stiffness < other.stiffness -> b
            else -> halfway(a, b)
        }
        figures[first] = one.withEnd(isStart, place)
        figures[second] = other.withEnd(isOtherStart, place)
    }

    /** Where two lines meet that cross or make a corner. */
    private fun meeting(one: Figure.Segment, other: Figure.Segment): Point? {
        val a = Segment(one.start, one.end)
        val b = Segment(other.start, other.end)
        return if (a.crossing(b) != null || a.angleTo(b) > Angle.EIGHTH) a.crossing(b, endless = true) else null
    }

    private fun halfway(a: Point, b: Point) = (a + b) / 2

    /** Of two shapes of unlike kinds the end of the less stiff one moves. */
    private val Figure.stiffness: Int get() = when (this) {
        is Figure.Arc -> 2
        is Figure.Bezier -> 1
        else -> 0
    }

    private companion object {
        /** Lines that go on almost straight are only joined over smaller gaps: a hundredth of a millimetre. */
        const val WELD = 10_000
    }
}

private fun Figure.end(isStart: Boolean): Point = when (this) {
    is Figure.Segment -> if (isStart) start else end
    is Figure.Arc -> if (isStart) start else end
    is Figure.Bezier -> if (isStart) start else end
    else -> error("a closed shape has no ends")
}

private fun Figure.withEnd(isStart: Boolean, to: Point): Figure = when (this) {
    is Figure.Segment -> if (isStart) copy(start = to) else copy(end = to)
    is Figure.Arc -> when (to) {
        end(isStart) -> this
        else -> if (isStart) Figure.Arc.through(to, mid, end) else Figure.Arc.through(start, mid, to)
    }
    is Figure.Bezier -> if (isStart) {
        copy(start = to, startControl = startControl + (to - start))
    } else {
        copy(end = to, endControl = endControl + (to - end))
    }
    else -> this
}
