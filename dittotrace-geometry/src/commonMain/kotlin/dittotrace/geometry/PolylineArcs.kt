package dittotrace.geometry

/** The index in [arcs] of the arc the segment from [index] is on, or [NO_ARC]. */
fun Polyline.arcIndex(index: Int): Int {
    val mark = mark(index)
    return if (mark.x != Polyline.NO_ARC && mark.y != Polyline.NO_ARC) mark.y else mark.x
}

/** Whether one arc ends and another starts at a point. */
fun Polyline.isSharedPoint(index: Int): Boolean {
    if (index >= points.size) return false
    val mark = mark(index)
    return mark.x != Polyline.NO_ARC && mark.y != Polyline.NO_ARC
}

fun Polyline.isOnArc(index: Int): Boolean = index < points.size && mark(index) != Polyline.NO_ARCS

/** Whether the segment from [index] stands for part of an arc. The one between two arcs that do not meet does not. */
fun Polyline.isArcSegment(index: Int): Boolean {
    if (marks == null) return false
    var next = index + 1
    if (next >= points.size) {
        if (next != points.size || !isClosed || !isSharedPoint(0)) return false
        next = 0
    }
    return isOnArc(index) && arcIndex(index) == mark(next).x
}

fun Polyline.isArcStart(index: Int): Boolean = isArcSegment(index) && (isSharedPoint(index) || arcs[arcIndex(index)].start == points[index])

fun Polyline.isArcEnd(index: Int): Boolean {
    if (index > points.size - 1) return false
    val previous = if (index == 0) points.size - 1 else index - 1
    return isArcSegment(previous) && (isSharedPoint(index) || arcs[arcIndex(index)].end == points[index])
}

internal fun Polyline.mark(index: Int): Point = marks?.get(index) ?: Polyline.NO_ARCS
