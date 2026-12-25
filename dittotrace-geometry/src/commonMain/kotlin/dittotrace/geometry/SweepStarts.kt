package dittotrace.geometry

import kotlin.math.abs

internal fun ClipSweep.addBounds(y: Int) {
    var finger = NONE
    while (nextMinimum < minima.size && minimumY(nextMinimum) == y) {
        val minimum = minima[nextMinimum++]
        val vertex = input.minima[minimum]
        var left = addEdge(vertex, -1, minimum)
        var right = addEdge(vertex, 1, minimum)
        val isTurned = when {
            isLevel(left) -> slope[left] == -Double.MAX_VALUE
            isLevel(right) -> slope[right] == Double.MAX_VALUE
            else -> slope[left] < slope[right]
        }
        if (isTurned) left = right.also { right = left }
        isLeftBound[left] = true
        insertLeft(left, finger)
        finger = left
        setWinding(left)
        val contributes = contributes(left)
        isLeftBound[right] = false
        winding[right] = winding[left]
        otherWinding[right] = otherWinding[left]
        insertRight(left, right)
        val at = bottomOf(left)
        if (contributes) {
            startRing(left, right, at, bottomMark[left], isNew = true)
            if (!isLevel(left)) joinLeft(left, at, bottomMark[left])
        }
        while (next[right] != NONE && isInOrder(next[right], right)) {
            val other = next[right]
            cross(right, other, bottomOf(right), bottomMark[right])
            swap(right, other)
        }
        if (isLevel(right)) {
            pushLevelEdge(right)
        } else {
            joinRight(right, bottomOf(right), bottomMark[right])
            levels.add(topOf(right).y, right)
        }
        if (isLevel(left)) pushLevelEdge(left) else levels.add(topOf(left).y, left)
    }
}

private fun ClipSweep.isInOrder(resident: Int, newcomer: Int): Boolean {
    if (xNow(newcomer) != xNow(resident)) return xNow(newcomer) > xNow(resident)
    val turn = orientation(topOf(resident), bottomOf(newcomer), topOf(newcomer))
    return if (turn != 0) turn < 0 else goesOnInOrder(resident, newcomer)
}

/** Two edges are in line, so what they do next decides. */
private fun ClipSweep.goesOnInOrder(resident: Int, newcomer: Int): Boolean {
    val at = bottomOf(newcomer)
    val residentTop = topOf(resident)
    val newcomerTop = topOf(newcomer)
    return when {
        !isHighest(resident) && residentTop.y > newcomerTop.y -> orientation(at, residentTop, vertexAt(nextVertex(resident))) <= 0
        !isHighest(newcomer) && newcomerTop.y > residentTop.y -> orientation(at, newcomerTop, vertexAt(nextVertex(newcomer))) >= 0
        else -> startsInOrder(resident, newcomer)
    }
}

private fun ClipSweep.startsInOrder(resident: Int, newcomer: Int): Boolean {
    val at = bottomOf(newcomer)
    val isLeft = isLeftBound[newcomer]
    val startTogether = bottomOf(resident).y == at.y && vertexAt(lowest[resident]).y == at.y
    if (!startTogether || isLeftBound[resident] != isLeft) return isLeft
    val partner = topOfPartner(resident)
    return orientation(partner, bottomOf(resident), topOf(resident)) == 0 ||
        (orientation(partner, at, topOfPartner(newcomer)) > 0) == isLeft
}

/** Puts an edge in its place. [finger] is the one put in before it at the same level: the search starts there where it can. */
private fun ClipSweep.insertLeft(e: Int, finger: Int) {
    touch(e)
    if (firstEdge == NONE) {
        firstEdge = e
        return
    }
    if (!isInOrder(firstEdge, e)) {
        next[e] = firstEdge
        previous[firstEdge] = e
        touch(firstEdge)
        firstEdge = e
        return
    }
    val isAfterFinger = finger != NONE && xNow(finger) < xNow(e) && (previous[finger] == NONE || xNow(previous[finger]) < xNow(e))
    var before = if (isAfterFinger) finger else edgeNear(e)
    while (next[before] != NONE && isInOrder(next[before], e)) before = next[before]
    columns[columnOf(e)] = e
    if (joinedTo[before] == ClipSweep.RIGHT) before = next[before]
    insertRight(before, e)
}

/** An edge that lies before [e] and most often close to it: walking all the way from the first one takes long on wide polygons. */
private fun ClipSweep.edgeNear(e: Int): Int {
    var column = columnOf(e)
    while (column >= 0 && !isPlaced(columns[column])) column--
    if (column < 0) return firstEdge
    var before = columns[column]
    while (previous[before] != NONE && xNow(before) >= xNow(e)) before = previous[before]
    return before
}

private fun ClipSweep.isPlaced(e: Int) = e != NONE && (previous[e] != NONE || next[e] != NONE)

private fun ClipSweep.columnOf(e: Int) = ((xNow(e).toLong() - leftmost) / columnWidth).toInt()

/** Splits the width of the input into columns. */
internal fun ClipSweep.setColumns() {
    var least = Int.MAX_VALUE
    var most = Int.MIN_VALUE
    for (v in 0 until input.count) {
        val x = vertexAt(v).x
        if (x < least) least = x
        if (x > most) most = x
    }
    leftmost = least
    columns = IntArray(minOf(minima.size, ClipSweep.MOST_COLUMNS)) { NONE }
    columnWidth = (most.toLong() - least) / columns.size + 1
}

private fun ClipSweep.insertRight(before: Int, e: Int) {
    val after = next[before]
    next[e] = after
    if (after != NONE) {
        previous[after] = e
        touch(after)
    }
    previous[e] = before
    next[before] = e
    touch(e)
}

private fun ClipSweep.setWinding(e: Int) {
    var other = previous[e]
    while (other != NONE && isClip[other] != isClip[e]) other = previous[other]
    if (other == NONE) {
        winding[e] = direction[e]
        other = firstEdge
    } else {
        winding[e] = when {
            fill == FillRule.EVEN_ODD -> direction[e]
            winding[other] * direction[other] < 0 -> when {
                abs(winding[other]) <= 1 -> direction[e]
                direction[other] * direction[e] < 0 -> winding[other]
                else -> winding[other] + direction[e]
            }
            direction[other] * direction[e] < 0 -> winding[other]
            else -> winding[other] + direction[e]
        }
        otherWinding[e] = otherWinding[other]
        other = next[other]
    }
    while (other != e) {
        if (isClip[other] != isClip[e]) {
            otherWinding[e] = if (fill == FillRule.EVEN_ODD) 1 - otherWinding[e] else otherWinding[e] + direction[other]
        }
        other = next[other]
    }
}

private fun ClipSweep.contributes(e: Int): Boolean {
    val isBoundary = when (fill) {
        FillRule.EVEN_ODD -> true
        FillRule.NON_ZERO -> abs(winding[e]) == 1
        FillRule.POSITIVE -> winding[e] == 1
    }
    if (!isBoundary) return false
    val isInOther = if (fill == FillRule.POSITIVE) otherWinding[e] > 0 else otherWinding[e] != 0
    return when (out.type) {
        ClipType.INTERSECTION -> isInOther
        ClipType.UNION -> !isInOther
        ClipType.DIFFERENCE -> isInOther == isClip[e]
        ClipType.XOR -> true
    }
}

/** Orders points by falling y, then by growing x. */
internal fun ClipSweep.sweepKey(p: Point) = (p.y.inv().toLong() shl Int.SIZE_BITS) or (p.x.toLong() - Int.MIN_VALUE)

internal fun ClipSweep.minimumY(index: Int) = vertexAt(input.minima[minima[index]]).y
