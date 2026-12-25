package dittotrace.board.view

import dittotrace.drawing.Figure
import dittotrace.drawing.Graphic
import dittotrace.drawing.shapes
import dittotrace.drawing.toPolyline
import dittotrace.geometry.Angle
import dittotrace.geometry.Arc
import dittotrace.geometry.Box
import dittotrace.geometry.BoxTree
import dittotrace.geometry.CompoundShape
import dittotrace.geometry.Contact
import dittotrace.geometry.Point
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.add
import dittotrace.geometry.arcIndex
import dittotrace.geometry.collides
import dittotrace.geometry.crossings
import dittotrace.geometry.first
import dittotrace.geometry.forEachContour
import dittotrace.geometry.forgetArcs
import dittotrace.geometry.isArcEnd
import dittotrace.geometry.last
import dittotrace.geometry.removeShape
import dittotrace.geometry.setPoint
import dittotrace.geometry.simplify
import dittotrace.geometry.squaredDistanceTo
import dittotrace.geometry.subtract
import dittotrace.geometry.toList
import dittotrace.geometry.unite

/** What keeps lines from being the outline of an area. [first] and [second] number the lines it is between. */
data class OutlineFault(val kind: Kind, val first: Int, val second: Int, val at: Point) {
    enum class Kind { NOT_CLOSED, CROSSING }
}

/** The [area] within lines, and what is wrong with them. One that is not [whole][isWhole] is only drawn in part, or not at all. */
class Outlines(val area: PolygonSet, val faults: List<OutlineFault>, val isWhole: Boolean)

/** Whether the figure goes about an area by itself. */
internal val Figure.isContour: Boolean get() = when (this) {
    is Figure.Polygon, is Figure.Circle, is Figure.Rectangle -> true
    is Figure.Ellipse -> !isArc
    else -> false
}

/**
 * The area that [lines] go about. Ends that are less than [reach] from each other count as joined, and curves become straight
 * lines that are at most [error] off, unless [keepsArcs]. An outline inside another cuts a hole in it.
 */
fun outlinesOf(lines: List<Graphic>, error: Int, reach: Int, keepsArcs: Boolean = false): Outlines =
    OutlineMaker(lines, error, reach, keepsArcs).outlines()

/** Where the closed outlines among [lines] cross each other. */
fun crossingOutlines(lines: List<Graphic>, error: Int, reach: Int): List<OutlineFault> =
    OutlineMaker(lines, error, reach, keepsArcs = true).crossings()

/** A [line] that is closed, and which of the lines given it is made of. */
class ClosedLine(val line: Polyline, val parts: List<Int>)

/** The closed lines among [lines] and what those make that go on from each other. */
fun closedLines(lines: List<Graphic>, error: Int, reach: Int): List<ClosedLine> =
    OutlineMaker(lines, error, reach, keepsArcs = true).closed()

/** Lines put end to end. [ends] and [owners] tell which line the segments up to a point are from. */
private class Contour(val line: Polyline) {
    private val ends = mutableListOf<Int>()
    private val owners = mutableListOf<Int>()

    val parts: List<Int> get() = owners

    fun mark(owner: Int) {
        ends += line.size
        owners += owner
    }

    fun forEachOwned(action: (Segment, Int) -> Unit) {
        var next = 0
        for (i in 0 until line.segmentCount) {
            while (next < ends.lastIndex && i + 1 >= ends[next]) next++
            action(line.segment(i), owners[next])
        }
    }
}

private class OutlineMaker(
    private val lines: List<Graphic>,
    private val error: Int,
    private val reach: Int,
    private val keepsArcs: Boolean,
) {
    private val faults = mutableListOf<OutlineFault>()
    private val isUsed = BooleanArray(lines.size)
    private val starts = lines.map { ends(it.figure)?.first }
    private val stops = lines.map { ends(it.figure)?.second }

    /** The ends of the open lines: that numbered `2 n` is the start of line `n`, and the next its other end. */
    private val byPlace: BoxTree by lazy(LazyThreadSafetyMode.NONE) {
        val open = lines.indices.filter { starts[it] != null }
        val places = open.flatMap { listOf(checkNotNull(starts[it]), checkNotNull(stops[it])) }
        BoxTree.of(places.map { Box(it.x, it.y, it.x, it.y) }, IntArray(places.size) { open[it / 2] * 2 + it % 2 })
    }

    fun outlines(): Outlines {
        val contours = contours().map { it.second }
        if (contours.any { !it.line.isClosed }) return Outlines(PolygonSet(), faults, false)
        val area = nested(contours.map { it.line })
        return Outlines(area, faults, !hasCrossing(area, contours))
    }

    fun closed(): List<ClosedLine> = contours().map { it.second }.filter { it.line.isClosed }.map { ClosedLine(it.line, it.parts) }

    fun crossings(): List<OutlineFault> {
        val closed = contours().filter { it.second.line.isClosed }
        val boxes = closed.map { it.second.line.box }
        val tree = BoxTree.of(boxes)
        val crossings = ArrayList<OutlineFault>()
        for (i in closed.indices) {
            val others = mutableListOf<Int>()
            tree.forEach(boxes[i]) { if (it > i) others += it }
            for (other in others.sorted()) {
                val at = closed[i].second.line.crossings(closed[other].second.line, properOnly = true).firstOrNull()?.at ?: continue
                crossings += OutlineFault(OutlineFault.Kind.CROSSING, closed[i].first, closed[other].first, at)
            }
        }
        return crossings
    }

    /** The contours that the lines make, each with the number of its first line. */
    private fun contours(): List<Pair<Int, Contour>> {
        val contours = ArrayList<Pair<Int, Contour>>()
        for (i in lines.indices) {
            if (isUsed[i]) continue
            isUsed[i] = true
            val figure = lines[i].figure
            contours += i to if (figure.isContour) Contour(closed(figure)).also { it.mark(i) } else chained(i)
        }
        return contours
    }

    private fun ends(figure: Figure): Pair<Point, Point>? = when {
        figure.isContour -> null
        figure is Figure.Segment -> figure.start to figure.end
        figure is Figure.Arc -> figure.start to figure.end
        figure is Figure.Bezier -> figure.start to figure.end
        else -> figure.toPolyline(error).let { it.first() to it.last() }
    }

    private fun closed(figure: Figure): Polyline {
        val line = when (figure) {
            is Figure.Circle -> Polyline().also {
                it.add(Arc.about(figure.center, figure.center + Point(figure.radius, 0), Angle.FULL), error)
            }
            is Figure.Rectangle -> figure.outline(error).copy()
            else -> figure.toPolyline(error).copy()
        }
        if (!keepsArcs) line.forgetArcs()
        line.isClosed = true
        return line
    }

    private fun chained(seed: Int): Contour {
        val chain = ArrayDeque(listOf(seed))
        var front = checkNotNull(starts[seed])
        var back = checkNotNull(stops[seed])
        var isClosed = false
        fun extend(isForward: Boolean) {
            var current = if (isForward) chain.last() else chain.first()
            var end = if (isForward) back else front
            while (true) {
                val (free, used) = neighbours(current, end)
                if (free < 0) {
                    if (chain.size > 1 && isNear(end, if (isForward) front else back)) {
                        isClosed = true
                    } else if (used >= 0) {
                        faults += OutlineFault(OutlineFault.Kind.CROSSING, current, used, end)
                    }
                    if (isForward) back = end else front = end
                    return
                }
                isUsed[free] = true
                if (isForward) chain.addLast(free) else chain.addFirst(free)
                end = otherEnd(free, end)
                current = free
            }
        }
        extend(isForward = true)
        if (!isClosed) extend(isForward = false)
        return joined(chain)
    }

    /** The end of [line] that is not the one at [p]. */
    private fun otherEnd(line: Int, p: Point): Point {
        val start = checkNotNull(starts[line])
        val stop = checkNotNull(stops[line])
        return if (p.squaredDistanceTo(start) < p.squaredDistanceTo(stop)) stop else start
    }

    private fun isNear(p: Point, q: Point) = p.squaredDistanceTo(q) <= reach.toLong() * reach

    /** The nearest line with an end at [p] that is not in a contour yet, and the nearest that is; -1 for none. */
    private fun neighbours(line: Int, p: Point): Pair<Int, Int> {
        var free = -1
        var used = -1
        var freeDistance = Long.MAX_VALUE
        var usedDistance = Long.MAX_VALUE
        byPlace.forEach(Box(p.x, p.y, p.x, p.y).inflated(reach)) { end ->
            val other = end / 2
            val distance = p.squaredDistanceTo(checkNotNull(if (end % 2 == 0) starts[other] else stops[other]))
            if (other == line || distance >= reach.toLong() * reach) return@forEach
            if (isUsed[other]) {
                if (distance < usedDistance || (distance == usedDistance && other < used)) {
                    used = other
                    usedDistance = distance
                }
            } else if (distance < freeDistance || (distance == freeDistance && other < free)) {
                free = other
                freeDistance = distance
            }
        }
        return free to used
    }

    private fun joined(chain: List<Int>): Contour {
        val first = chain.first()
        val start = if (chain.size == 1) checkNotNull(starts[first]) else freeEnd(first, chain[1])
        val contour = Contour(Polyline())
        contour.line.add(start)
        var end = start
        for (line in chain) {
            end = contour.line.append(lines[line].figure, line, end)
            contour.mark(line)
        }
        close(contour.line)
        if (!contour.line.isClosed) {
            reportGap(contour.line.first())
            reportGap(contour.line.last())
        }
        return contour
    }

    private fun freeEnd(line: Int, next: Int): Point {
        val start = checkNotNull(starts[line])
        val stop = checkNotNull(stops[line])
        fun gap(p: Point) = minOf(p.squaredDistanceTo(checkNotNull(starts[next])), p.squaredDistanceTo(checkNotNull(stops[next])))
        return if (gap(start) <= gap(stop)) stop else start
    }

    /** Adds [figure], line number [line], to this one that ends at [from], and returns where it ends then. */
    private fun Polyline.append(figure: Figure, line: Int, from: Point): Point {
        val end = otherEnd(line, from)
        when (figure) {
            is Figure.Segment -> add(end)
            is Figure.Arc -> {
                val arc = Polyline()
                arc.add(Arc(from, figure.mid, end), error)
                if (!keepsArcs) arc.forgetArcs()
                add(arc)
            }
            else -> {
                val points = figure.toPolyline(error).points.toList()
                for (p in if (end == stops[line]) points else points.asReversed()) add(p)
            }
        }
        return end
    }

    /** Moves the last point of [line] onto its first where they are near each other, and so closes it. */
    private fun close(line: Polyline) {
        val start = line.first()
        if (!isNear(start, line.last())) return
        if (start != line.last() && line.size > 2) {
            if (line.isArcEnd(line.lastIndex)) {
                val arc = line.arcs[line.arcIndex(line.lastIndex)]
                line.removeShape(line.lastIndex)
                line.add(Arc(arc.start, arc.mid, start), error)
            } else {
                line.setPoint(line.lastIndex, start)
            }
        }
        line.isClosed = true
    }

    /** Names the two lines nearest to an open end at [p]. */
    private fun reportGap(p: Point) {
        val near = byPlace.nearest(p, ENDS_TO_TRY).map { it / 2 }
        val one = near.first()
        val other = near.find { it != one } ?: one
        val first = minOf(one, other)
        val second = maxOf(one, other)
        if (faults.any { it.kind == OutlineFault.Kind.NOT_CLOSED && it.first == first && it.second == second }) return
        val at = if (one == other) p else middleOfGap(one, other) ?: p
        faults += OutlineFault(OutlineFault.Kind.NOT_CLOSED, first, second, at)
    }

    private fun middleOfGap(one: Int, other: Int): Point? {
        val a = CompoundShape(lines[one].shapes(error))
        val b = CompoundShape(lines[other].shapes(error))
        val contact = Contact()
        return if (a.collides(b, Int.MAX_VALUE / 2, contact)) contact.at else null
    }

    /** For each contour the others that it lies in. */
    private fun parents(contours: List<Polyline>, tree: BoxTree): List<List<Int>> = contours.mapIndexed { i, contour ->
        val p = contour.first()
        val around = mutableListOf<Int>()
        tree.forEach(Box(p.x, p.y, p.x, p.y)) { if (it != i && contours[it].contains(p)) around += it }
        around.sorted()
    }

    /** The contours as outlines and, where they are inside an odd number of others, as holes. */
    private fun nested(contours: List<Polyline>): PolygonSet {
        val boxes = contours.map { it.box }
        val tree = BoxTree.of(boxes)
        val parents = parents(contours, tree)
        val crossing = if (keepsArcs) BooleanArray(contours.size) else crossing(contours, boxes, tree)
        val area = PolygonSet()
        val outlineOf = IntArray(contours.size) { -1 }
        for ((i, contour) in contours.withIndex()) {
            if (parents[i].size % 2 == 0 && (parents[i].isEmpty() || !crossing[i])) outlineOf[i] = area.addOutline(contour)
        }
        if (crossing.any { it }) {
            combine(contours, parents, crossing, area)
        } else {
            for ((i, contour) in contours.withIndex()) {
                if (parents[i].size % 2 == 0) continue
                val parent = parents[i].find { parents[it].size == parents[i].size - 1 } ?: continue
                area.addHole(contour, outlineOf[parent])
            }
        }
        return area
    }

    private fun crossing(contours: List<Polyline>, boxes: List<Box>, tree: BoxTree): BooleanArray {
        val crossing = BooleanArray(contours.size)
        for (i in contours.indices) {
            tree.forEach(boxes[i]) { other ->
                if (other > i && contours[i].crossings(contours[other], properOnly = true).isNotEmpty()) {
                    crossing[i] = true
                    crossing[other] = true
                }
            }
        }
        return crossing
    }

    /** Cuts out what is in other contours or crosses them, and puts islands back in. */
    private fun combine(contours: List<Polyline>, parents: List<List<Int>>, crossing: BooleanArray, area: PolygonSet) {
        val cutouts = PolygonSet()
        val islands = PolygonSet()
        for ((i, contour) in contours.withIndex()) {
            if (parents[i].isEmpty()) continue
            (if (parents[i].size % 2 == 1 || crossing[i]) cutouts else islands).addOutline(contour)
        }
        if (cutouts.isNotEmpty()) {
            cutouts.simplify()
            area.subtract(cutouts)
        }
        if (islands.isNotEmpty()) {
            islands.simplify()
            area.unite(islands)
        }
    }

    private fun hasCrossing(area: PolygonSet, contours: List<Contour>): Boolean {
        val segments = ArrayList<Segment>()
        area.forEachContour { line -> for (i in 0 until line.segmentCount) segments += line.segment(i).ordered() }
        segments.sortWith(compareBy({ it.a }, { it.b }))
        val owners by lazy(LazyThreadSafetyMode.NONE) {
            HashMap<Segment, Int>().also { map ->
                contours.forEach { it.forEachOwned { segment, owner -> map[segment.ordered()] = owner } }
            }
        }
        var found = false
        for (i in segments.indices) {
            val one = segments[i]
            for (k in i + 1 until segments.size) {
                val other = segments[k]
                if (other.a.x > one.b.x) break
                val at = (if (one == other) one.a else one.crossing(other, ignoreEnds = true)) ?: continue
                found = true
                faults += OutlineFault(OutlineFault.Kind.CROSSING, owners[one] ?: NO_LINE, owners[other] ?: NO_LINE, at)
            }
        }
        return found
    }

    private fun Segment.ordered() = if (a <= b) this else Segment(b, a)

    private companion object {
        const val ENDS_TO_TRY = 8
        const val NO_LINE = -1
    }
}
