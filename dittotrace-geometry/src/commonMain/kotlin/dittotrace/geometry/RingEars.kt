package dittotrace.geometry

internal fun VertexRing.isEar(b: Int): Boolean {
    val a = previous[b]
    val c = next[b]
    if (area(a, b, c) >= 0 || isBlockedAsBefore(a, b, c)) return false
    val lowest = placeOf(minOf(x[a], x[b], x[c]), minOf(y[a], y[b], y[c]))
    val highest = placeOf(maxOf(x[a], x[b], x[c]), maxOf(y[a], y[b], y[c]))
    val found = if (hasBlockers) indexedBlocker(a, b, c, lowest, highest) else linkedBlocker(a, b, c, lowest, highest)
    if (found != NONE) blocker[b] = found
    return found == NONE
}

private fun VertexRing.isBlockedAsBefore(a: Int, b: Int, c: Int): Boolean {
    val known = blocker[b]
    return known != NONE && next[known] != NONE && blocks(known, a, b, c)
}

private fun VertexRing.blocks(p: Int, a: Int, b: Int, c: Int) =
    p != a && p != c && isInTriangle(p, a, b, c) && area(previous[p], p, next[p]) >= 0

private fun VertexRing.linkedBlocker(a: Int, b: Int, c: Int, lowest: Int, highest: Int): Int {
    var p = nextPlace[b]
    while (p != NONE && place[p] <= highest) {
        if (blocks(p, a, b, c)) return p
        p = nextPlace[p]
    }
    p = previousPlace[b]
    while (p != NONE && place[p] >= lowest) {
        if (blocks(p, a, b, c)) return p
        p = previousPlace[p]
    }
    return NONE
}

private fun VertexRing.indexedBlocker(a: Int, b: Int, c: Int, lowest: Int, highest: Int): Int {
    var from = 0
    var to = blockers.size
    while (from < to) {
        val middle = (from + to) ushr 1
        if (blockerPlaces[middle] < lowest) from = middle + 1 else to = middle
    }
    while (from < blockers.size && blockerPlaces[from] <= highest) {
        val p = blockers[from++]
        // Corners that were clipped stay in the index without a neighbour.
        if (next[p] != NONE && blocks(p, a, b, c)) return p
    }
    return NONE
}

/** Only corners that turn inwards can block an ear, so where there are many corners those get an index of their own. */
internal fun VertexRing.indexBlockers(start: Int) {
    val found = IntList()
    forEach(start) { v ->
        isIndexed[v] = area(previous[v], v, next[v]) >= 0
        if (isIndexed[v]) {
            setPlace(v)
            found.add(v)
        }
    }
    val order = IntArray(found.size) { it }
    order.sortByKeys(LongArray(found.size) { place[found[it]].toLong() })
    blockers = IntArray(found.size) { found[order[it]] }
    blockerPlaces = IntArray(found.size) { place[blockers[it]] }
    hasBlockers = true
}

internal fun VertexRing.dropBlockers() {
    hasBlockers = false
}

/** Whether clipping made [v] turn inwards after the index was made. */
internal fun VertexRing.isNewBlocker(v: Int): Boolean = !isIndexed[v] && area(previous[v], v, next[v]) >= 0

internal fun VertexRing.isInTriangle(p: Int, a: Int, b: Int, c: Int): Boolean {
    val px = x[p]
    val py = y[p]
    val ax = x[a] - px
    val ay = y[a] - py
    val bx = x[b] - px
    val by = y[b] - py
    val cx = x[c] - px
    val cy = y[c] - py
    return cx * ay - ax * cy >= 0 && ax * by - bx * ay >= 0 && bx * cy - cx * by >= 0
}
