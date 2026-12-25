package dittotrace.geometry

import kotlin.math.abs

private const val MICRON = 1000.0

internal fun Polyline.marksToChange(): PointList = marks ?: PointList(points.size).also { made ->
    repeat(points.size) { made.add(Polyline.NO_ARCS) }
    marks = made
}

internal fun Polyline.arcsToChange(): MutableList<Arc> = arcList ?: mutableListOf<Arc>().also { arcList = it }

internal inline fun Polyline.changeMarks(change: (Int) -> Int) {
    val marks = marks ?: return
    for (i in 0 until marks.size) {
        val mark = marks[i]
        if (mark != Polyline.NO_ARCS) marks[i] = Point(change(mark.x), change(mark.y))
    }
}

/** Leaves an arc's points where they are and forgets that they stand for it. */
internal fun Polyline.forgetArc(index: Int) {
    val arcs = arcList ?: return
    if (index >= arcs.size) return
    val marks = marksToChange()
    for (i in 0 until marks.size) {
        val mark = marks[i]
        if (mark == Polyline.NO_ARCS) continue
        fun kept(arc: Int) = if (arc == index) {
            Polyline.NO_ARC
        } else if (arc > index) {
            arc - 1
        } else {
            arc
        }
        val first = kept(mark.x)
        val second = kept(mark.y)
        marks[i] = if (first == Polyline.NO_ARC) Point(second, Polyline.NO_ARC) else Point(first, second)
    }
    arcs.removeAt(index)
    if (arcs.isEmpty()) {
        this.marks = null
        arcList = null
    }
    fixClosingArc()
}

/** Forgets every arc, leaving straight lines. */
fun Polyline.forgetArcs() {
    marks = null
    arcList = null
}

internal fun Polyline.mergeEnds() {
    if (points.size <= 1) return
    if (isClosed) {
        if (points.first() == points.last()) dropLastPoint()
    } else if (isSharedPoint(0)) {
        val marks = marksToChange()
        points.add(points.first())
        marks.add(Point(marks.first().x, Polyline.NO_ARC))
        marks[0] = Point(marks.first().y, Polyline.NO_ARC)
    }
}

private fun Polyline.dropLastPoint() {
    val marks = marks
    if (marks != null) {
        val arc = arcIndex(marks.size - 1)
        if (arc != Polyline.NO_ARC) marks[0] = Point(arc, marks.first().x)
        marks.removeLast()
    }
    points.removeLast()
    rotateToArcStart()
}

/** Turns the points until the first is not in the middle of an arc. */
internal fun Polyline.rotateToArcStart() {
    val marks = marks ?: return
    if (points.size <= 1) return
    var turns = 0
    while (turns <= points.size && arcIndex(lastIndexBack(turns)) != Polyline.NO_ARC && !startsArcRound(lastIndexBack(turns))) turns++
    if (turns == 0 || turns > points.size) return
    points.rotateLeft(points.size - turns)
    marks.rotateLeft(marks.size - turns)
}

/** Whether the arc of a point goes on from there, over the end of the line too. */
private fun Polyline.startsArcRound(index: Int): Boolean =
    arcIndex(index) == mark((index + 1) % points.size).x && (isSharedPoint(index) || arcs[arcIndex(index)].start == points[index])

private fun Polyline.lastIndexBack(turns: Int) = (points.size - turns) % points.size

/** Only a shared first point can carry the closing segment of an arc, so an arc that lost it is forgotten. */
internal fun Polyline.fixClosingArc() {
    if (!isClosed || points.size < 2 || isSharedPoint(0)) return
    val arc = arcIndex(points.size - 1)
    if (arc != Polyline.NO_ARC && arcs[arc].end != points.last()) forgetArc(arc)
}

/** Cuts the arc a point is on in two there. With [shared] both pieces hold the point, else the first ends one before. */
internal fun Polyline.splitArc(index: Int, shared: Boolean = false) {
    val isStart = !isSharedPoint(index) && isArcStart(index)
    if (isStart || !isOnArc(index)) return
    if (!isSharedPoint(index) && !isArcEnd(index)) {
        splitInside(index, shared)
    } else if (!shared && index != 0) {
        shortenArc(index)
    }
}

/** Takes the last point off the arc that ends at [index]. */
private fun Polyline.shortenArc(index: Int) {
    val marks = marksToChange()
    val arcs = arcsToChange()
    val first = marks[index].x
    val whole = arcs[first]
    val newEnd = points[index - 1]
    val piece = Arc.ofCenter(whole.start, newEnd, whole.center, whole.isClockwise)
    if (newEnd == whole.start || whole.start == whole.end || !pieceFits(whole, piece, index - 1, -1)) {
        forgetArc(first)
        return
    }
    arcs[first] = piece
    marks[index] = Point(marks[index].y, Polyline.NO_ARC)
}

private fun Polyline.splitInside(index: Int, shared: Boolean) {
    val arcs = arcsToChange()
    val current = arcIndex(index)
    val whole = arcs[current]
    if (whole.start == whole.end) {
        forgetArc(current)
        return
    }
    val firstEnd = if (shared) index else index - 1
    val before = Arc.ofCenter(whole.start, points[firstEnd], whole.center, whole.isClockwise)
    val after = Arc.ofCenter(points[index], whole.end, whole.center, whole.isClockwise)
    val previousIsOnArc = index > 0 && arcIndex(index - 1) == current
    val keepFirst = shared || (points[firstEnd] != whole.start && previousIsOnArc)
    when {
        !pieceFits(whole, after, index, 1) || (keepFirst && !pieceFits(whole, before, firstEnd, -1)) -> forgetArc(current)
        !shared && points[firstEnd] == whole.start -> cutFirstSegment(index, current, after)
        !keepFirst -> arcs[current] = after
        else -> insertPiece(current, before, after, index, shared)
    }
}

/** The cut is on the first segment of the arc, so the point before it is no longer on the arc. */
private fun Polyline.cutFirstSegment(index: Int, arc: Int, rest: Arc) {
    val marks = marksToChange()
    val mark = marks[index - 1]
    marks[index - 1] = if (isSharedPoint(index - 1)) Point(mark.x, Polyline.NO_ARC) else Point(Polyline.NO_ARC, mark.y)
    arcsToChange()[arc] = rest
    fixClosingArc()
}

/**
 * Whether an arc cut down to a [piece] still passes through its points, walked from [from] in steps of [step]: off by
 * no more than twice what the whole arc is, and by no more than a micron where the whole arc is that close.
 */
private fun Polyline.pieceFits(whole: Arc, piece: Arc, from: Int, step: Int): Boolean {
    fun offset(arc: Arc, p: Point) = abs((p.toReal() - arc.center.toReal()).length - arc.radius)
    val farEnd = if (step > 0) piece.end else piece.start
    var wholeOff = 0.0
    var pieceOff = 0.0
    var i = from
    repeat(points.size) {
        wholeOff = maxOf(wholeOff, offset(whole, points[i]))
        pieceOff = maxOf(pieceOff, offset(piece, points[i]))
        if (points[i] == farEnd) return pieceOff <= 2 * wholeOff + 1 && (wholeOff > MICRON || pieceOff <= MICRON)
        i = (i + step).mod(points.size)
    }
    return false
}

private fun Polyline.insertPiece(current: Int, before: Arc, after: Arc, index: Int, shared: Boolean) {
    val firstOfSecond = if (shared) index + 1 else index
    val marks = marksToChange()
    val arcs = arcsToChange()
    arcs[current] = before
    arcs.add(current + 1, after)
    // A shared first point of a closed line is where the closing arc ends.
    val firstIsEnd = isSharedPoint(0)
    for (i in 0 until marks.size) {
        val mark = marks[i]
        if (mark == Polyline.NO_ARCS) continue
        val inSecond = i >= firstOfSecond
        val endsInSecond = inSecond || (i == 0 && firstIsEnd)
        val x = if (mark.x > current || (mark.x == current && endsInSecond)) mark.x + 1 else mark.x
        val y = if (mark.y > current || (mark.y == current && inSecond)) mark.y + 1 else mark.y
        marks[i] = Point(x, y)
    }
    if (shared) marks[index] = Point(marks[index].x, current + 1)
}
