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
        val way = Direction.of(segment(i))
        val wayBefore = if (i > 0) Direction.of(segment(i - 1)) else null
        val traces = listOf(false, true).map { cornerTrace(this[i], place, it) }
        val ways = traces.filter { it.segmentCount > 0 }.map { Direction.of(it.segment(0)) }
        val picked =
            endDirection?.let { end ->
                traces.take(ways.size).find {
                    it.size > 1 && Direction.of(
                        it.segment(it.segmentCount - 1),
                    ) == end
                }
            }
                ?: ways.indexOf(way).let { traces.getOrNull(it) }
                ?: ways.indexOfFirst { wayBefore != null && it?.cornerWith(wayBefore) == Corner.OBTUSE }.let { traces.getOrNull(it) }
                ?: continue
        return slice(0, i).also { it.add(picked) }
    }
    return cornerTrace(first(), place, Direction.of(last() - this[size - 2])?.isDiagonal == true)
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
    val target = snappedSide(to, index)
    val line = path.copy()
    var at = index
    if (at == 0 || line.isOnArc(at)) {
        line.insert(if (at > 0) at + 1 else 0, line[at])
        at++
    }
    if (at ==
        line.segmentCount - 1
    ) {
        line.insert(line.lastIndex, line.last())
    } else if (line.isOnArc(at + 1)) {
        line.insert(at + 1, line[at + 1])
    }

    val way = Direction.of(line.segment(at)) ?: return
    var wayBefore = Direction.of(line.segment(at - 1)) ?: way.turned(-1)
    var wayAfter = Direction.of(line.segment(at + 1)) ?: way.turned(1)
    if (wayBefore == way) {
        wayBefore = way.turned(-1)
        line.insert(at, line[at])
        at++
    }
    if (wayAfter == way) {
        wayAfter = way.turned(1)
        line.insert(at + 1, line[at + 1])
    }
    val before = line.segment(at - 1)
    val after = line.segment(at + 1)
    val dragged = line.segment(at)

    fun turnsWide(other: Direction) = other.cornerWith(way).let { it == Corner.OBTUSE || it == Corner.BACK }
    fun guides(from: Point, first: Int) = listOf(first, -first).map { Segment(from, from + way.turned(it).step) }
    val guidesBefore = when {
        index == 0 -> guides(dragged.a, 1)
        turnsWide(wayBefore) -> guides(before.a, -1)
        else -> listOf(Segment(dragged.a, dragged.a + wayBefore.step))
    }
    val guidesAfter = when {
        index == path.segmentCount - 1 -> guides(dragged.b, 1)
        turnsWide(wayAfter) -> guides(after.b, -1)
        else -> listOf(Segment(dragged.b, dragged.b + wayAfter.step))
    }

    val moved = Segment(target, target + way.step)
    var best = Polyline()
    var least = Long.MAX_VALUE
    for (guideBefore in guidesBefore) {
        for (guideAfter in guidesAfter) {
            val first = moved.lineCrossing(guideBefore) ?: continue
            val second = moved.lineCrossing(guideAfter) ?: continue
            val trial = joined(before, first, second, after)
            if (trial.length < least) {
                least = trial.length
                best = trial
            }
        }
    }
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
    if (index !in path.indices) return
    val number = path.arcIndex(index)
    if (number < 0) return
    val first = path.indices.first { path.arcIndex(it) == number }
    val last = path.indices.last { path.arcIndex(it) == number }
    val old = path.arcs[number]
    fun tangentAt(end: Point) = (end - old.center).perpendicular.let { Segment(end - it, end + it) }
    val tangentAtStart = tangentAt(old.start)
    val tangentAtEnd = tangentAt(old.end)
    val before = if (first > 0) Segment(path[first - 1], path[first]).takeIf { isInLine(it, tangentAtStart) } else null
    val after = if (last < path.lastIndex) Segment(path[last], path[last + 1]).takeIf { isInLine(it, tangentAtEnd) } else null
    val crossing = tangentAtStart.lineCrossing(tangentAtEnd)
    if (crossing == null && (before == null || after == null)) return
    val sideBefore = before ?: Segment(crossing!!, old.start)
    val sideAfter = after ?: Segment(crossing!!, old.end)

    val corner = sideBefore.lineCrossing(sideAfter) ?: return
    val place = placeWithinReach(to, corner, old, sideBefore, sideAfter) ?: return
    val circle = Circle.touching(sideBefore, sideAfter, place)?.takeIf { it.radius > 0 } ?: return
    var start = sideBefore.lineProjection(circle.center)
    var end = sideAfter.lineProjection(circle.center)
    var lastBefore = if (before != null) first - 1 else first
    var firstAfter = if (after != null) last + 1 else last
    if ((end - start).length <= SHORTEST_STUB) {
        path = rebuilt(lastBefore, null, firstAfter)
        return
    }
    if (first > 0) {
        val anchor = path[lastBefore]
        if ((anchor - start).length <= SHORTEST_STUB) {
            start = anchor
            lastBefore--
        }
    }
    if (last < path.lastIndex) {
        val anchor = path[firstAfter]
        if ((anchor - end).length <= SHORTEST_STUB) {
            end = anchor
            firstAfter++
        }
    }
    path = rebuilt(lastBefore, Arc(start, arcMiddle(start, end, circle.center), end, old.width), firstAfter)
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
