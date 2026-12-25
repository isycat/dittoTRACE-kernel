package dittotrace.geometry

import kotlin.math.abs

/** What a winding counts for: how far it is into the filled part. */
internal fun ClipSweep.depth(winding: Int) = if (fill == FillRule.POSITIVE) winding else abs(winding)

private fun ClipSweep.hotBefore(e: Int): Int {
    var before = previous[e]
    while (before != NONE && !isHot(before)) before = previous[before]
    return before
}

internal fun ClipSweep.startRing(e1: Int, e2: Int, at: Point, mark: Int, isNew: Boolean = false): Int {
    val started = out.addRing()
    ring[e1] = started
    ring[e2] = started
    val before = hotBefore(e1)
    val isFirstFront = if (before == NONE) isNew else isFront(before) != isNew
    if (before != NONE && isTree) out.setOwner(started, checkNotNull(ring[before]))
    started.frontEdge = if (isFirstFront) e1 else e2
    started.backEdge = if (isFirstFront) e2 else e1
    val op = addPoint(at, mark, started)
    started.points = op
    return op
}

/** Adds a point where the edge is. A ring's points go from the one of its front edge on to the one of its back edge. */
internal fun ClipSweep.extend(e: Int, at: Point, mark: Int): Int {
    val to = checkNotNull(ring[e])
    val isFront = to.frontEdge == e
    val front = to.points
    val back = out.next[front]
    val near = if (isFront) front else back
    if (at == out.point(near)) return near
    val op = addPoint(at, mark, to)
    out.previous[back] = op
    out.previous[op] = front
    out.next[op] = back
    out.next[front] = op
    if (isFront) to.points = op
    return op
}

/** Closes a ring where its two edges meet, or joins the two rings of the edges. */
internal fun ClipSweep.finishRing(e1: Int, e2: Int, at: Point, mark: Int): Int {
    if (joinedTo[e1] != ClipSweep.NOT_JOINED) unjoin(e1, at, mark)
    if (joinedTo[e2] != ClipSweep.NOT_JOINED) unjoin(e2, at, mark)
    if (isFront(e1) == isFront(e2)) {
        hasFailed = true
        return NONE
    }
    val op = extend(e1, at, mark)
    val first = checkNotNull(ring[e1])
    val second = checkNotNull(ring[e2])
    if (first === second) {
        first.points = op
        if (isTree) {
            val before = hotBefore(e1)
            first.isSweepRing = true
            first.isSweepOuter = isFront(e1)
            if (before == NONE) first.owner = null else out.setOwner(first, checkNotNull(ring[before]))
        }
        ring[first.frontEdge] = null
        ring[first.backEdge] = null
        first.frontEdge = NONE
        first.backEdge = NONE
        first.owner?.let { if (it.frontEdge == NONE) first.owner = out.real(it) }
    } else if (first.number < second.number) {
        joinRings(e1, e2)
    } else {
        joinRings(e2, e1)
    }
    return op
}

/** Joins the ring of [e2] to that of [e1]; the two edges are done with them. */
private fun ClipSweep.joinRings(e1: Int, e2: Int) {
    val to = checkNotNull(ring[e1])
    val from = checkNotNull(ring[e2])
    val toStart = to.points
    val fromStart = from.points
    val toEnd = out.next[toStart]
    val fromEnd = out.next[fromStart]
    out.previous[fromEnd] = toStart
    out.next[toStart] = fromEnd
    out.next[fromStart] = toEnd
    out.previous[toEnd] = fromStart
    if (to.frontEdge == e1) {
        to.points = fromStart
        to.frontEdge = from.frontEdge
        if (to.frontEdge != NONE) ring[to.frontEdge] = to
    } else {
        to.backEdge = from.backEdge
        if (to.backEdge != NONE) ring[to.backEdge] = to
    }
    from.frontEdge = NONE
    from.backEdge = NONE
    from.points = NONE
    out.setOwner(from, to)
    from.isJoined = true
    ring[e1] = null
    ring[e2] = null
}

internal fun ClipSweep.swapRings(e1: Int, e2: Int) {
    val first = ring[e1]
    val second = ring[e2]
    if (first === second) {
        if (first != null) first.frontEdge = first.backEdge.also { first.backEdge = first.frontEdge }
        return
    }
    if (first != null) if (first.frontEdge == e1) first.frontEdge = e2 else first.backEdge = e2
    if (second != null) if (second.frontEdge == e2) second.frontEdge = e1 else second.backEdge = e1
    ring[e1] = second
    ring[e2] = first
}

internal fun ClipSweep.unjoin(e: Int, at: Point, mark: Int) {
    val left = if (joinedTo[e] == ClipSweep.RIGHT) e else previous[e]
    val right = next[left]
    joinedTo[left] = ClipSweep.NOT_JOINED
    joinedTo[right] = ClipSweep.NOT_JOINED
    startRing(left, right, at, mark, isNew = true)
}

internal fun ClipSweep.joinLeft(e: Int, at: Point, mark: Int, isCrossing: Boolean = false) {
    val before = previous[e]
    if (before == NONE || !canJoin(before, e, at)) return
    if (isCrossing) {
        if (squaredLineDistance(at, bottomOf(before), topOf(before)) > ClipSweep.JOIN_REACH_LEFT) return
    } else if (xNow(e) != xNow(before)) {
        return
    }
    if (orientation(topOf(e), at, topOf(before)) == 0) join(before, e, e, at, mark)
}

internal fun ClipSweep.joinRight(e: Int, at: Point, mark: Int, isCrossing: Boolean = false) {
    val after = next[e]
    if (after == NONE || !canJoin(e, after, at)) return
    if (isCrossing) {
        if (squaredLineDistance(at, bottomOf(after), topOf(after)) > ClipSweep.JOIN_REACH_RIGHT) return
    } else if (xNow(e) != xNow(after)) {
        return
    }
    if (orientation(topOf(e), at, topOf(after)) == 0) join(e, after, e, at, mark)
}

private fun ClipSweep.canJoin(left: Int, right: Int, at: Point): Boolean {
    val isUpright = !isLevel(left) && !isLevel(right)
    if (!isUpright || !isHot(left) || !isHot(right)) return false
    val isTrivial = (at.y < topOf(left).y + 2L || at.y < topOf(right).y + 2L) && (bottomOf(left).y > at.y || bottomOf(right).y > at.y)
    return !isTrivial
}

private fun ClipSweep.join(left: Int, right: Int, e: Int, at: Point, mark: Int) {
    val first = checkNotNull(ring[left])
    val second = checkNotNull(ring[right])
    // A filled region between the edges ends here, and linking their ends without this point would cut it off.
    if (first !== second && first.frontEdge == left) extend(e, at, mark)
    when {
        first === second -> finishRing(left, right, at, mark)
        first.number < second.number -> joinRings(left, right)
        else -> joinRings(right, left)
    }
    joinedTo[left] = ClipSweep.RIGHT
    joinedTo[right] = ClipSweep.LEFT
}

internal fun ClipSweep.addPoint(at: Point, mark: Int, to: Ring): Int {
    val op = out.addPoint(at, mark, to)
    if (isCollecting) unmarked.add(op)
    return op
}
