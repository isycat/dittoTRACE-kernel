package dittotrace.geometry

/** The index where the arc or segment after the one at [index] starts, or -1 where it is the last. */
fun Polyline.nextShape(index: Int): Int {
    val last = points.size - 1
    if (index < 0 || index >= last) return -1
    if (!isOnArc(index)) {
        return if (index == last - 1) {
            if (isClosed) last else -1
        } else {
            index + 1
        }
    }
    val arc = arcIndex(index)
    var next = index
    while (next < last && arcIndex(next) == arc) next++
    val mark = mark(next)
    val stillOnArc = mark.x == arc || mark.y == arc
    // The last point of the arc is wanted, not the one after it.
    if (next - index > 1 && !stillOnArc) next--
    return if (next == last && (!isClosed || isArcSegment(next))) -1 else next
}

fun Polyline.reversed(): Polyline {
    val line = Polyline(points.copy().also { it.reverse() }, width = width)
    val marks = marks
    if (marks != null) {
        val turned = marks.copy()
        turned.reverse()
        val count = arcs.size
        for (i in 0 until turned.size) {
            val mark = turned[i]
            if (mark == Polyline.NO_ARCS) continue
            turned[i] =
                if (mark.y == Polyline.NO_ARC) Point(count - mark.x - 1, Polyline.NO_ARC) else Point(count - mark.y - 1, count - mark.x - 1)
        }
        line.takeMarks(turned, arcs.asReversed().mapTo(mutableListOf()) { it.reversed })
    }
    line.closedNow = isClosed
    return line
}

/** The part from [from] to [to], both included. An arc that is cut comes back as the arc of its part. */
fun Polyline.slice(from: Int, to: Int = lastIndex, error: Int = Polyline.ARC_ERROR): Polyline {
    val part = Polyline()
    val startsInArc = isArcSegment(from) && !isArcStart(from)
    if (marks == null || (startsInArc && from == to)) {
        for (i in from..to) part.add(points[i])
        return part
    }
    val first = if (startsInArc) from + part.addCutArc(this, from, to) else from
    var i = first
    while (i != -1 && i <= to) {
        if (i == first && !isArcStart(i)) part.add(points[i])
        i = if (isArcStart(i)) part.addArcUpTo(this, i, to, error) else part.addSegmentUpTo(this, i, to)
    }
    return part
}

/** Adds the end of the segment of [line] that starts at [start], unless an arc starts there; returns where the next piece starts. */
private fun Polyline.addSegmentUpTo(line: Polyline, start: Int, to: Int): Int {
    val next = line.nextShape(start)
    val nextIsArc = next >= 0 && line.isArcSegment(next)
    if (!nextIsArc && start < line.segmentCount && start < to) add(line.segment(start).b)
    return next
}

/** Adds the arc of [line] that starts at [start], cut off at [to]; returns where the next piece starts, or -1 after the last. */
private fun Polyline.addArcUpTo(line: Polyline, start: Int, to: Int, error: Int): Int {
    val next = line.nextShape(start)
    val isCut = next > to || (next < 0 && to != line.lastIndex)
    when {
        !isCut -> add(line.arcs[line.arcIndex(start)], error)
        start == to -> add(line.points[start])
        else -> addCutArc(line, start, to)
    }
    return if (isCut) -1 else next
}

/** Adds the points of [line]'s arc from [from] to at most [to] with the arc through them; returns how many they are. */
private fun Polyline.addCutArc(line: Polyline, from: Int, to: Int): Int {
    val index = line.arcIndex(from)
    val arc = line.arcs[index]
    val marks = marksToChange()
    val arcs = arcsToChange()
    var i = from
    while (i <= to && line.arcIndex(i) == index) {
        points.add(line.points[i])
        marks.add(Point(arcs.size, Polyline.NO_ARC))
        i++
    }
    val last = if (from == 0 || line.isArcStart(from)) line.points[to] else points.last()
    arcs.add(Arc.ofCenter(line.points[from], last, arc.center, arc.isClockwise))
    changed()
    return i - from
}

/**
 * Makes the point of the line nearest to [p] one of its points and returns its index, or -1 where the line does not
 * pass [p]. With [exact], a point that is already at [p] is the answer.
 */
fun Polyline.splitAt(p: Point, exact: Boolean = false): Int {
    val found = indexOf(p)
    if (found >= 0 && exact) return found
    var least = 2
    var at = -1
    for (i in 0 until segmentCount) {
        val segment = segment(i)
        val distance = segment.distanceTo(p)
        // A point very close to one that is there would make a slight dent.
        if (distance < least && segment.a != p && segment.b != p) {
            least = distance
            if (found < 0 || i < found) at = i
        }
    }
    if (at < 0) at = found
    if (at < 0 || points[at] == p) return at
    val index = at + 1
    if (isArcSegment(at)) {
        val arc = arcIndex(at)
        points.insert(index, p)
        marksToChange().insert(index, Point(arc, Polyline.NO_ARC))
        changed()
        splitArc(index, shared = true)
    } else {
        insert(index, p)
    }
    return index
}

/** Splits the line at the points nearest to [start] and [end] into what is before, between and after them. */
fun Polyline.splitBetween(start: Point, end: Point): PolylineParts {
    val to = nearestPoint(end, allowInsideArcs = false)
    val from = nearestPoint(start, allowInsideArcs = false)
    var line = copy()
    line.splitAt(to, exact = true)
    line.splitAt(from, exact = true)
    if (line.indexOf(from) > line.indexOf(to)) line = line.reversed()
    val first = line.indexOf(from)
    val last = line.indexOf(to)
    return PolylineParts(line.slice(0, first), line.slice(first, last), line.slice(last))
}

fun Polyline.indexOf(p: Point, tolerance: Int = 0): Int {
    if (tolerance == 0) return points.indexOf(p)
    for (i in points.indices) if ((points[i] - p).length <= tolerance) return i
    return -1
}

/** The first segment within [tolerance] of [p], or -1. */
fun Polyline.segmentAt(p: Point, tolerance: Int = 1): Int {
    for (i in 0 until segmentCount) if (segment(i).distanceTo(p) <= tolerance) return i
    return -1
}
