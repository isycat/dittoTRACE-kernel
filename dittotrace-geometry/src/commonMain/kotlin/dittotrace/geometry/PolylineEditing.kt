package dittotrace.geometry

fun Polyline.insert(index: Int, p: Point) {
    if (index == points.size) {
        add(p)
        return
    }
    if (index > 0 && isOnArc(index)) splitArc(index)
    // A point put before a shared first point lands on the last segment of the closing arc.
    if (index == 0 && isClosed && isSharedPoint(0)) {
        val marks = marksToChange()
        marks[0] = Point(marks[0].y, Polyline.NO_ARC)
        fixClosingArc()
    }
    points.insert(index, p)
    marks?.insert(index, Polyline.NO_ARCS)
    changed()
}

fun Polyline.insert(index: Int, arc: Arc, error: Int = Polyline.ARC_ERROR) {
    if (index > 0 && isOnArc(index)) splitArc(index)
    var position = arcs.size
    for (i in points.size - 1 downTo index) {
        val mark = mark(i)
        if (mark != Polyline.NO_ARCS) position = maxOf(mark.x, mark.y)
    }
    val marks = marksToChange()
    changeMarks { if (it >= position) it + 1 else it }
    arcsToChange().add(position, arc.withWidth(0))
    val line = arc.toPolyline(error)
    points.insertAll(index, line.points)
    val newMarks = PointList(line.size)
    repeat(line.size) { newMarks.add(Point(position, Polyline.NO_ARC)) }
    marks.insertAll(index, newMarks)
    changed()
}

fun Polyline.replace(from: Int, to: Int, p: Point) {
    remove(from, to)
    insert(from, p)
}

/** Puts [line] in place of the points from [from] to [to], both included. */
fun Polyline.replace(from: Int, to: Int, line: Polyline) {
    var start = from
    var end = to
    val added = line.copy()
    if (added.isNotEmpty() && added.first() == points[start]) {
        start++
        added.remove(0)
    }
    if (added.isNotEmpty() && added.last() == points[end] && end > 0) {
        end--
        added.remove(added.lastIndex)
    }
    remove(start, end)
    if (added.isEmpty()) return
    val shift = arcs.size
    points.insertAll(start, added.points)
    val addedMarks = added.marks
    if (marks != null || addedMarks != null) {
        added.changeMarks { if (it == Polyline.NO_ARC) Polyline.NO_ARC else it + shift }
        val marks = marks ?: PointList().also { made ->
            repeat(points.size - added.size) { made.add(Polyline.NO_ARCS) }
            marks = made
        }
        marks.insertAll(start, addedMarks ?: added.marksToChange())
        if (added.arcs.isNotEmpty()) arcsToChange().addAll(added.arcs)
    }
    changed()
}

fun Polyline.remove(index: Int) = remove(index, index)

/** Removes the points from [from] to [to], both included. Arcs that lose some of their points are cut there. */
fun Polyline.remove(from: Int, to: Int) {
    // A point shared by the first and last arc is two points while the line is open.
    val closed = isClosed
    isClosed = false
    removeOpen(from, to)
    isClosed = closed
}

private fun Polyline.removeOpen(from: Int, to: Int) {
    var start = from
    var end = to
    if (start >= points.size || end >= points.size || start > end) return
    if (marks != null) {
        if (!isArcStart(start) && isOnArc(start)) splitArc(start)
        if (isSharedPoint(start)) start++
        if (!isArcEnd(end) && isOnArc(end) && end < points.size - 1) splitArc(end + 1, shared = true)
        if (isSharedPoint(end)) end--
        if (start > end) return
        forgetArcsWithin(start, end)
    }
    points.removeRange(start, end + 1)
    marks?.removeRange(start, end + 1)
    changed()
}

private fun Polyline.forgetArcsWithin(start: Int, end: Int) {
    val lost = mutableSetOf<Int>()
    for (i in start..end) {
        val mark = mark(i)
        if (isSharedPoint(i) && i == start) {
            lost.add(mark.y)
        } else if (isSharedPoint(i) && i == end) {
            lost.add(mark.x)
        } else {
            lost.add(mark.x)
            lost.add(mark.y)
        }
    }
    lost.remove(Polyline.NO_ARC)
    for (arc in lost.sortedDescending()) forgetArc(arc)
}

/** Removes the point, or the whole arc it is on. */
fun Polyline.removeShape(index: Int) {
    if (index !in indices) return
    if (!isOnArc(index)) {
        remove(index)
        return
    }
    val arc = arcIndex(index)
    var start = index
    if (!isArcStart(start)) while (start > 0 && arcIndex(start - 1) == arc) start--
    val end = if (!isArcEnd(index) || start == index) nextShape(index) else index
    remove(start, if (end < 0) lastIndex else end)
}

/** Moves a point. An arc it is on is forgotten. */
fun Polyline.setPoint(index: Int, p: Point) {
    points[index] = p
    while (isOnArc(index)) {
        val mark = mark(index)
        forgetArc(if (mark.x != Polyline.NO_ARC) mark.x else mark.y)
    }
    changed()
}
