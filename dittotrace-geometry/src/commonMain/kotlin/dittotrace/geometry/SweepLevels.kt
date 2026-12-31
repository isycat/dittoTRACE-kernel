package dittotrace.geometry

/** Drops the vertices along a level run; where points in line are kept only spikes go. */
private fun ClipSweep.followLevel(e: Int) {
    var isMoved = false
    while (vertexAt(nextVertex(e)).y == topOf(e).y) {
        val v = nextVertex(e)
        val p = vertexAt(v)
        if (out.keepInLine && (p.x < topOf(e).x) != (bottomOf(e).x < topOf(e).x)) break
        topVertex[e] = v
        top[e] = p.packed
        topMark[e] = input.mark[v]
        isMoved = true
        if (isHighest(e)) break
    }
    if (isMoved) setSlope(e)
}

private fun ClipSweep.goesUpFrom(at: Point, e: Int) = e != NONE && bottomOf(e) == at && !isLevel(e)

/** Goes on to the next edge of the bound. */
private fun ClipSweep.advance(e: Int) {
    bottom[e] = top[e]
    bottomMark[e] = topMark[e]
    val v = nextVertex(e)
    topVertex[e] = v
    top[e] = input.at[v]
    topMark[e] = input.mark[v]
    val at = bottomOf(e)
    val mark = bottomMark[e]
    setX(e, at.x)
    setSlope(e)
    touch(e)
    if (joinedTo[e] != ClipSweep.NOT_JOINED) unjoin(e, at, mark)
    if (isLevel(e)) {
        followLevel(e)
        return
    }
    levels.add(topOf(e).y, e)
    // Rounded places can hide that edges from one point are in the wrong order.
    var before = previous[e]
    while (goesUpFrom(at, before) && orientation(topOf(before), at, topOf(e)) > 0) {
        cross(before, e, at, mark)
        swap(before, e)
        before = previous[e]
    }
    var after = next[e]
    while (goesUpFrom(at, after) && orientation(topOf(after), at, topOf(e)) < 0) {
        cross(e, after, at, mark)
        swap(e, after)
        after = next[e]
    }
    joinLeft(e, at, mark)
    joinRight(e, at, mark, isCrossing = true)
}

/** The highest point at this level that the bound of a level edge ends in, or [NONE] where it goes on up. */
private fun ClipSweep.levelEnd(e: Int): Int {
    var v = topVertex[e]
    val y = vertexAt(v).y
    val steps = if (direction[e] > 0) input.next else input.previous
    while (vertexAt(steps[v]).y == y) v = steps[v]
    return if (input.isHighest(v)) v else NONE
}

internal fun ClipSweep.doLevelEdge(e: Int) {
    val end = levelEnd(e)
    if (isHot(e)) levelRuns.add(extend(e, Point(xNow(e), bottomOf(e).y), bottomMark[e]))
    while (true) {
        if (passOthers(e, end)) return
        if (vertexAt(nextVertex(e)).y != topOf(e).y) break
        if (isHot(e)) extend(e, topOf(e), topMark[e])
        advance(e)
    }
    if (isHot(e)) levelRuns.add(extend(e, topOf(e), topMark[e]))
    advance(e)
}

/** Crosses a level edge with the others on its way to its end, and says whether that was the end of its bound. */
private fun ClipSweep.passOthers(e: Int, end: Int): Boolean {
    val limit = if (bottomOf(e).x == topOf(e).x) xNow(e) else topOf(e).x
    val goesRight = if (bottomOf(e).x == topOf(e).x) isEndAfter(e, end) else xNow(e) < limit
    var other = if (goesRight) next[e] else previous[e]
    while (other != NONE) {
        if (end != NONE && topVertex[other] == end) {
            finishLevelEdge(e, other, end, goesRight)
            return true
        }
        if (end != topVertex[e] && isPastEnd(e, other, limit, goesRight)) return false
        passOther(e, other, goesRight)
        other = if (goesRight) next[e] else previous[e]
        ring[e]?.let { levelRuns.add(if (it.frontEdge == e) it.points else out.next[it.points]) }
    }
    return false
}

private fun ClipSweep.isEndAfter(e: Int, end: Int): Boolean {
    var other = next[e]
    while (other != NONE && topVertex[other] != end) other = next[other]
    return other != NONE
}

private fun ClipSweep.passOther(e: Int, other: Int, goesRight: Boolean) {
    val at = Point(xNow(other), bottomOf(e).y)
    startCollecting()
    if (goesRight) {
        cross(e, other, at, 0)
        swap(e, other)
        joinLeft(other, at, 0)
        markCollected(e, other)
    } else {
        cross(other, e, at, 0)
        swap(other, e)
        joinRight(other, at, 0)
        markCollected(other, e)
    }
    setX(e, xNow(other))
}

/** Whether a level edge that does not end the bound ends before it gets to [other]. */
private fun ClipSweep.isPastEnd(e: Int, other: Int, limit: Int, goesRight: Boolean): Boolean {
    if (if (goesRight) xNow(other) > limit else xNow(other) < limit) return true
    if (xNow(other) != topOf(e).x || isLevel(other)) return false
    val after = vertexAt(nextVertex(e))
    val there = xAt(other, after.y)
    return if (goesRight) there >= after.x else there <= after.x
}

private fun ClipSweep.finishLevelEdge(e: Int, other: Int, end: Int, goesRight: Boolean) {
    if (isHot(e)) {
        if (joinedTo[other] != ClipSweep.NOT_JOINED) unjoin(other, topOf(other), topMark[other])
        while (topVertex[e] != end) {
            extend(e, topOf(e), topMark[e])
            advance(e)
        }
        if (goesRight) finishRing(e, other, topOf(e), topMark[e]) else finishRing(other, e, topOf(e), topMark[e])
    }
    removeEdge(other)
    removeEdge(e)
}

/** Only the edges that end here change, and nothing they do changes the order of those still to come. */
internal fun ClipSweep.doTops() {
    if (ending.size > 1) orderEnding()
    for (i in 0 until ending.size) {
        val e = ending[i]
        val isGone = previous[e] == NONE && next[e] == NONE && e != firstEdge
        if (!isGone) if (isHighest(e)) finishBound(e) else passVertex(e)
    }
}

/** Puts the edges that end at this level in order from the left. */
private fun ClipSweep.orderEnding() {
    if (ending.size > ClipSweep.FEW) {
        val places = ending.toIntArray()
        if (endingKeys.size < rows) endingKeys = LongArray(next.size)
        for (e in places) endingKeys[e] = topOf(e).x.toLong()
        places.sortByKeys(endingKeys)
        for (i in places.indices) ending[i] = places[i]
    } else {
        for (i in 1 until ending.size) {
            val e = ending[i]
            var k = i
            while (k > 0 && topOf(ending[k - 1]).x > topOf(e).x) ending[k] = ending[--k]
            ending[k] = e
        }
    }
    var from = 0
    while (from < ending.size) {
        val at = topOf(ending[from])
        var to = from + 1
        while (to < ending.size && topOf(ending[to]) == at) to++
        if (to - from > 1) orderEndingAt(at, from, to)
        from = to
    }
}

/** Edges that end in one point are beside each other, with none but others through that point between them. */
private fun ClipSweep.orderEndingAt(at: Point, from: Int, to: Int) {
    var e = ending[from]
    while (previous[e] != NONE && xNow(previous[e]) == at.x) e = previous[e]
    var i = from
    while (i < to && e != NONE) {
        if (topOf(e) == at) ending[i++] = e
        e = next[e]
    }
}

private fun ClipSweep.passVertex(e: Int) {
    if (isHot(e)) extend(e, topOf(e), topMark[e])
    advance(e)
    if (isLevel(e)) pushLevelEdge(e)
}

/** Ends two bounds in the highest point they share. */
private fun ClipSweep.finishBound(e: Int) {
    var partner = next[e]
    while (partner != NONE && topVertex[partner] != topVertex[e]) partner = next[partner]
    // The partner is a level edge, which ends both when its turn comes.
    if (partner == NONE) return
    val at = topOf(e)
    val mark = topMark[e]
    if (joinedTo[e] != ClipSweep.NOT_JOINED) unjoin(e, at, mark)
    if (joinedTo[partner] != ClipSweep.NOT_JOINED) unjoin(partner, topOf(partner), topMark[partner])
    while (next[e] != partner) {
        val other = next[e]
        cross(e, other, at, mark)
        swap(e, other)
    }
    if (isHot(e)) finishRing(e, partner, at, mark)
    removeEdge(e)
    removeEdge(partner)
}
