package dittotrace.routing

import dittotrace.geometry.Arc
import dittotrace.geometry.Circle
import dittotrace.geometry.Corner
import dittotrace.geometry.Direction
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Segment
import dittotrace.geometry.add
import dittotrace.geometry.arcIndex
import dittotrace.geometry.cornerTrace
import dittotrace.geometry.first
import dittotrace.geometry.insert
import dittotrace.geometry.isArcSegment
import dittotrace.geometry.isOnArc
import dittotrace.geometry.last
import dittotrace.geometry.lineCrossing
import dittotrace.geometry.lineDistance
import dittotrace.geometry.lineProjection
import dittotrace.geometry.replace
import dittotrace.geometry.reversed
import dittotrace.geometry.setPoint
import dittotrace.geometry.simplify
import dittotrace.geometry.slice
import dittotrace.geometry.squaredDistanceTo
import dittotrace.geometry.toReal
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin

/** Moves the corner of the path at [index] to [to], and keeps the path straight and diagonal unless it [isFree]. */
fun Line.dragCorner(to: Point, index: Int, isFree: Boolean = false, endDirection: Direction? = null) {
    path = if (isFree) path.withFreeCorner(to, index) else withCorner(to, index, endDirection)
}

private fun Polyline.withFreeCorner(to: Point, index: Int): Polyline {
    val line = copy()
    var at = index
    if (isOnArc(at)) {
        if (at == 0 || !isOnArc(at - 1)) {
            line.insert(at, this[at])
        } else if (at == lastIndex || !isArcSegment(at)) {
            at++
            line.insert(at, this[at - 1])
        }
    }
    line.setPoint(at, to)
    line.simplify()
    return line
}

private fun Line.withCorner(to: Point, index: Int, endDirection: Direction?): Polyline {
    val place = snappedCorner(to, index)
    val line = when (index) {
        0 -> path.reversed().endingAt(place, endDirection).reversed()

        path.segmentCount -> path.endingAt(place, endDirection)

        else -> {
            val whole = path.copy()
            if (index + 1 < whole.size && whole.isOnArc(index + 1)) whole.insert(index + 1, whole[index + 1])
            val before = whole.slice(0, index).endingAt(place, endDirection)
            before.add(whole.slice(index).reversed().endingAt(place, endDirection).reversed())
            before
        }
    }
    line.simplify()
    return line
}

/** This path with as much of its end replaced as it takes to end at [place] with a straight and a diagonal piece. */
private fun Polyline.endingAt(place: Point, endDirection: Direction?): Polyline {
    if (size == 1) return cornerTrace(first(), place, false)
    if (segmentCount == 1) return cornerTrace(first(), place, Direction.of(this[0] - this[1])?.isDiagonal == true)
    for (i in segmentCount - 1 downTo 0) {
        val way = wayFrom(i, place, endDirection) ?: continue
        return slice(0, i).also { it.add(way) }
    }
    return cornerTrace(first(), place, Direction.of(last() - this[size - 2])?.isDiagonal == true)
}

/**
 * A way to [place] from where the side [i] starts: one that arrives in [endDirection], or that starts like the side, or that makes
 * a wide corner with the side before.
 */
private fun Polyline.wayFrom(i: Int, place: Point, endDirection: Direction?): Polyline? {
    val wayBefore = if (i > 0) Direction.of(segment(i - 1)) else null
    val traces = listOf(false, true).map { cornerTrace(this[i], place, it) }
    val ways = traces.filter { it.segmentCount > 0 }.map { Direction.of(it.segment(0)) }
    fun arrives(trace: Polyline) = trace.size > 1 && Direction.of(trace.segment(trace.segmentCount - 1)) == endDirection
    val arriving = if (endDirection == null) null else traces.take(ways.size).find(::arrives)
    val wide = if (wayBefore == null) -1 else ways.indexOfFirst { it?.cornerWith(wayBefore) == Corner.OBTUSE }
    return arriving ?: traces.getOrNull(ways.indexOf(Direction.of(segment(i)))) ?: traces.getOrNull(wide)
}

/** [to], or the place close to it where two sides around the corner would meet. */
private fun Line.snappedCorner(to: Point, index: Int): Point {
    if (snapDistance <= 0) return to
    val from = maxOf(index - 2, 0)
    var least = Int.MAX_VALUE
    var place = to
    for (i in from..minOf(index + 2, path.segmentCount - 1)) {
        val a = path.segment(i)
        val way = Direction.of(a) ?: continue
        for (j in from until i) {
            val b = path.segment(j)
            if (Direction.of(b)?.cornerWith(way) != Corner.OBTUSE) continue
            val at = a.lineCrossing(b) ?: continue
            val distance = (at - to).length
            if (distance < snapDistance && distance < least) {
                least = distance
                place = at
            }
        }
    }
    return place
}

/** Moves the side of the path at [index] through [to]. The sides next to it grow, shrink or turn with it. */
fun Line.dragSegment(to: Point, index: Int) {
    val way = Direction.of(path.segment(index)) ?: return
    val target = snappedSide(to, index)
    val best = HeldSide(path, index, way).movedThrough(target)
    val result = path.copy()
    when {
        result.size == 1 -> path = best
        index == 0 -> result.replace(0, 1, best)
        index == result.segmentCount - 1 -> result.replace(result.size - 2, result.size - 1, best)
        else -> result.replace(index, index + 1, best)
    }
    if (result.size > 1) path = result
    path.simplify()
}

/** The side [index] of [path], which goes [way], between the sides it can slide along: its neighbours, or ones of no length yet. */
private class HeldSide(private val path: Polyline, private val index: Int, private val way: Direction) {
    private val wayBefore: Direction
    private val wayAfter: Direction
    private val before: Segment
    private val dragged: Segment
    private val after: Segment

    init {
        val line = path.copy()
        var at = index
        if (at == 0 || line.isOnArc(at)) {
            line.insert(if (at > 0) at + 1 else 0, line[at])
            at++
        }
        if (at == line.segmentCount - 1) {
            line.insert(line.lastIndex, line.last())
        } else if (line.isOnArc(at + 1)) {
            line.insert(at + 1, line[at + 1])
        }
        val oldBefore = Direction.of(line.segment(at - 1)) ?: way.turned(-1)
        val oldAfter = Direction.of(line.segment(at + 1)) ?: way.turned(1)
        if (oldBefore == way) line.insert(at, line[at++])
        if (oldAfter == way) line.insert(at + 1, line[at + 1])
        wayBefore = if (oldBefore == way) way.turned(-1) else oldBefore
        wayAfter = if (oldAfter == way) way.turned(1) else oldAfter
        before = line.segment(at - 1)
        dragged = line.segment(at)
        after = line.segment(at + 1)
    }

    private fun turnsWide(other: Direction) = other.cornerWith(way).let { it == Corner.OBTUSE || it == Corner.BACK }

    private fun guides(from: Point, first: Int) = listOf(first, -first).map { Segment(from, from + way.turned(it).step) }

    private fun guidesBefore(): List<Segment> = when {
        index == 0 -> guides(dragged.a, 1)
        turnsWide(wayBefore) -> guides(before.a, -1)
        else -> listOf(Segment(dragged.a, dragged.a + wayBefore.step))
    }

    private fun guidesAfter(): List<Segment> = when {
        index == path.segmentCount - 1 -> guides(dragged.b, 1)
        turnsWide(wayAfter) -> guides(after.b, -1)
        else -> listOf(Segment(dragged.b, dragged.b + wayAfter.step))
    }

    /** The shortest way with the side through [target] and with its neighbours. */
    fun movedThrough(target: Point): Polyline {
        val moved = Segment(target, target + way.step)
        val starts = guidesBefore().mapNotNull(moved::lineCrossing)
        val ends = guidesAfter().mapNotNull(moved::lineCrossing)
        return starts.flatMap { start -> ends.map { joined(before, start, it, after) } }.minByOrNull { it.length } ?: Polyline()
    }
}

/** The way from [before] over [first] and [second] to [after], cut short where it crosses itself. */
private fun joined(before: Segment, first: Point, second: Point, after: Segment): Polyline {
    val a = Segment(before.a, first)
    val b = Segment(second, after.b)
    val line = Polyline()
    line.add(before.a)
    val short = a.crossing(after) ?: b.crossing(before) ?: a.crossing(b)
    if (short != null) {
        line.add(short)
    } else {
        line.add(first)
        line.add(second)
    }
    line.add(after.b)
    return line
}

/** [to], or a point on a side two further that goes the same way and is close. */
private fun Line.snappedSide(to: Point, index: Int): Point {
    if (snapDistance == 0) return to
    val way = Direction.of(path.segment(index))
    var least = Int.MAX_VALUE
    var place = to
    for (other in intArrayOf(index - 2, index + 2)) {
        if (other !in 0 until path.segmentCount) continue
        val side = path.segment(other)
        if (Direction.of(side) != way) continue
        val distance = side.lineDistance(to)
        if (distance < least && distance <= snapDistance) {
            least = distance
            place = side.a
        }
    }
    return place
}

/** Moves the arc of the path at [index] so that it goes through [to] and still touches the lines on both sides of it. */
fun Line.dragArc(to: Point, index: Int) {
    val number = if (index in path.indices) path.arcIndex(index) else -1
    if (number < 0) return
    val old = path.arcs[number]
    val before = sideAt(path.indices.first { path.arcIndex(it) == number }, -1, old, old.start)
    val after = sideAt(path.indices.last { path.arcIndex(it) == number }, 1, old, old.end)
    val crossing = before.tangent.lineCrossing(after.tangent)
    val sideBefore = before.line ?: crossing?.let { Segment(it, old.start) }
    val sideAfter = after.line ?: crossing?.let { Segment(it, old.end) }
    val circle = if (sideBefore == null || sideAfter == null) null else touchingCircle(to, old, sideBefore, sideAfter)
    if (circle == null || sideBefore == null || sideAfter == null) return
    val chord = Segment(sideBefore.lineProjection(circle.center), sideAfter.lineProjection(circle.center))
    path = if (chord.length <= SHORTEST_STUB) {
        rebuilt(before.corner, null, after.corner)
    } else {
        withArc(circle, chord, old.width, before, after)
    }
}

/** The path with the arc of [circle] on [chord] between [before] and [after]. No stub is left between it and a corner next to it. */
private fun Line.withArc(circle: Circle, chord: Segment, width: Int, before: ArcSide, after: ArcSide): Polyline {
    val isAtBefore = before.hasStubTo(chord.a)
    val isAtAfter = after.hasStubTo(chord.b)
    val start = if (isAtBefore) path[before.corner] else chord.a
    val end = if (isAtAfter) path[after.corner] else chord.b
    val arc = Arc(start, arcMiddle(start, end, circle.center), end, width)
    return rebuilt(if (isAtBefore) before.corner - 1 else before.corner, arc, if (isAtAfter) after.corner + 1 else after.corner)
}

/**
 * What an arc of [path] goes on into at one end: a [line] along its [tangent] there, if any. [corner] is the last one that stays
 * where it is, and [isLast] says that the path ends with the arc.
 */
private class ArcSide(val path: Polyline, val tangent: Segment, val line: Segment?, val corner: Int, val isLast: Boolean) {
    fun hasStubTo(p: Point) = !isLast && (path[corner] - p).length <= SHORTEST_STUB
}

/** The side of [arc] at its corner [index], of which the path goes on by [step]. */
private fun Line.sideAt(index: Int, step: Int, arc: Arc, end: Point): ArcSide {
    val tangent = (end - arc.center).perpendicular.let { Segment(end - it, end + it) }
    val next = index + step
    val isLast = next !in path.indices
    val side = if (isLast) {
        null
    } else if (step < 0) {
        Segment(path[next], path[index])
    } else {
        Segment(path[index], path[next])
    }
    val line = side?.takeIf { isInLine(it, tangent) }
    return ArcSide(path, tangent, line, if (line != null) next else index, isLast)
}

/** The circle that touches both sides and goes through [to], or as near to it as it can. */
private fun touchingCircle(to: Point, old: Arc, sideBefore: Segment, sideAfter: Segment): Circle? {
    val corner = sideBefore.lineCrossing(sideAfter) ?: return null
    val place = placeWithinReach(to, corner, old, sideBefore, sideAfter) ?: return null
    return Circle.touching(sideBefore, sideAfter, place)?.takeIf { it.radius > 0 }
}

private fun Line.rebuilt(lastBefore: Int, arc: Arc?, firstAfter: Int): Polyline {
    val line = Polyline()
    if (lastBefore >= 0) line.add(path.slice(0, lastBefore))
    if (arc != null) line.add(arc)
    if (firstAfter <= path.lastIndex) line.add(path.slice(firstAfter))
    return line
}

private fun isInLine(a: Segment, b: Segment): Boolean {
    val along = (a.b - a.a).toReal()
    val other = (b.b - b.a).toReal()
    if (along.length <= 0.0 || other.length <= 0.0) return false
    val sine = abs(along.cross(other)) / (along.length * other.length)
    return asin(sine.coerceIn(0.0, 1.0)) * HALF_TURN / PI <= MOST_TANGENT_ERROR
}

/** [to], or the closest place to it where an arc between the two sides can still go through. */
private fun placeWithinReach(to: Point, corner: Point, old: Arc, before: Segment, after: Segment): Point? {
    fun farther(a: Point, b: Point) = if ((a - corner).length > (b - corner).length) a else b
    val farBefore = farther(before.a, before.b)
    val farAfter = farther(after.a, after.b)
    val shorter = if (farther(farBefore, farAfter) == farAfter) farBefore else farAfter
    val toStart = Segment(corner, old.start)
    val toEnd = Segment(corner, old.end)
    val widest = Circle.touching(toStart, toEnd, shorter) ?: return null
    val a = toStart.lineProjection(widest.center)
    val b = toEnd.lineProjection(widest.center)
    val sides = listOf(Segment(a, corner), Segment(b, corner), Segment(a, b))
    var place = to
    if (sides.any { it.side(old.mid) != it.side(place) }) {
        place =
            sides.map { it.nearestPoint(to) }.reduce { best, p -> if (p.squaredDistanceTo(to) < best.squaredDistanceTo(to)) p else best }
    }
    return if ((place - widest.center).length < widest.radius) widest.nearestPoint(place) else place
}

/** The middle of the shorter arc from [start] to [end] around [center]. */
internal fun arcMiddle(start: Point, end: Point, center: Point): Point {
    val arc = Arc.ofCenter(start, end, center)
    return if (abs(arc.sweep.degrees) <= HALF_TURN) arc.mid else Arc.ofCenter(start, end, center, clockwise = true).mid
}

private const val SHORTEST_STUB = 500
private const val MOST_TANGENT_ERROR = 1.0
private const val HALF_TURN = 180.0
