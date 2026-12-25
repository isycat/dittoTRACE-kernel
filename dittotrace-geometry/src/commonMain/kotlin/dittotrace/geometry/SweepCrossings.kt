package dittotrace.geometry

/** What happens to the windings and the rings where [e1] and [e2] cross. */
internal fun ClipSweep.cross(e1: Int, e2: Int, at: Point, mark: Int) {
    if (joinedTo[e1] != ClipSweep.NOT_JOINED) unjoin(e1, at, mark)
    if (joinedTo[e2] != ClipSweep.NOT_JOINED) unjoin(e2, at, mark)
    crossWindings(e1, e2)
    val isHidden = (!isHot(e1) && !isEdge(e1)) || (!isHot(e2) && !isEdge(e2))
    when {
        isHidden -> Unit
        isHot(e1) && isHot(e2) -> crossRings(e1, e2, at, mark)
        isHot(e1) || isHot(e2) -> {
            remark(extend(if (isHot(e1)) e1 else e2, at, mark), e1, e2)
            swapRings(e1, e2)
        }
        startsRing(e1, e2) -> remark(startRing(e1, e2, at, mark), e1, e2)
    }
}

/** Whether an edge is a boundary by its own winding. */
private fun ClipSweep.isEdge(e: Int) = depth(winding[e]) in 0..1

private fun ClipSweep.crossRings(e1: Int, e2: Int, at: Point, mark: Int) {
    val isEnd = !isEdge(e1) || !isEdge(e2) || (isClip[e1] != isClip[e2] && out.type != ClipType.XOR)
    if (isEnd) {
        remark(finishRing(e1, e2, at, mark), e1, e2)
    } else if (isFront(e1) || ring[e1] === ring[e2]) {
        val last = finishRing(e1, e2, at, mark)
        val first = startRing(e1, e2, at, mark)
        remark(last, e1, e2)
        remark(first, e1, e2)
    } else {
        val first = extend(e1, at, mark)
        val second = extend(e2, at, mark)
        remark(first, e1, e2)
        remark(second, e1, e2)
        swapRings(e1, e2)
    }
}

private fun ClipSweep.crossWindings(e1: Int, e2: Int) {
    if (isClip[e1] == isClip[e2]) {
        if (fill == FillRule.EVEN_ODD) {
            winding[e1] = winding[e2].also { winding[e2] = winding[e1] }
            return
        }
        winding[e1] = if (winding[e1] + direction[e2] == 0) -winding[e1] else winding[e1] + direction[e2]
        winding[e2] = if (winding[e2] - direction[e1] == 0) -winding[e2] else winding[e2] - direction[e1]
    } else if (fill == FillRule.EVEN_ODD) {
        otherWinding[e1] = if (otherWinding[e1] == 0) 1 else 0
        otherWinding[e2] = if (otherWinding[e2] == 0) 1 else 0
    } else {
        otherWinding[e1] += direction[e2]
        otherWinding[e2] -= direction[e1]
    }
}

private fun ClipSweep.startsRing(e1: Int, e2: Int): Boolean {
    if (isClip[e1] != isClip[e2]) return true
    if (depth(winding[e1]) != 1 || depth(winding[e2]) != 1) return false
    val other1 = depth(otherWinding[e1])
    val other2 = depth(otherWinding[e2])
    return when (out.type) {
        ClipType.UNION -> other1 <= 0 && other2 <= 0
        ClipType.DIFFERENCE -> if (isClip[e1]) other1 > 0 && other2 > 0 else other1 <= 0 && other2 <= 0
        ClipType.XOR -> true
        ClipType.INTERSECTION -> other1 > 0 && other2 > 0
    }
}

/** Marks a point as the crossing of two edges, the one of the subject taken first. */
private fun ClipSweep.remark(op: Int, e1: Int, e2: Int) {
    if (marks == null || op == NONE) return
    for (i in 0 until unmarked.size) if (unmarked[i] == op) unmarked[i] = NONE
    val first = if (isClip[e1]) e2 else e1
    val second = if (isClip[e1]) e1 else e2
    out.mark[op] = marks.at(bottomMark[first], topMark[first], bottomMark[second], topMark[second])
}

internal fun ClipSweep.startCollecting() {
    isCollecting = marks != null
}

internal fun ClipSweep.markCollected(e1: Int, e2: Int) {
    isCollecting = false
    for (i in 0 until unmarked.size) if (unmarked[i] != NONE) remark(unmarked[i], e1, e2)
    unmarked.clear()
}
