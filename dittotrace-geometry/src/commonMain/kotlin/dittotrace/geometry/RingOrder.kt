package dittotrace.geometry

private const val CELLS = 32767.0

internal fun VertexRing.placeOf(px: Double, py: Double): Int {
    val column = (((px - box.left) / box.width).coerceIn(0.0, 1.0) * CELLS).toInt()
    val row = (((py - box.top) / box.height).coerceIn(0.0, 1.0) * CELLS).toInt()
    return spread(column) or (spread(row) shl 1)
}

/** Calls [action] with all corners not further than [reach] from [v] in either direction, and some that are. */
internal inline fun VertexRing.forEachNear(v: Int, reach: Int, action: (Int) -> Unit) {
    val highest = placeOf(x[v] + reach, y[v] + reach)
    val lowest = placeOf(x[v] - reach, y[v] - reach)
    var p = nextPlace[v]
    while (p != NONE && place[p] <= highest) {
        action(p)
        p = nextPlace[p]
    }
    p = previousPlace[v]
    while (p != NONE && place[p] >= lowest) {
        action(p)
        p = previousPlace[p]
    }
}

/** Puts a zero before each of the lower 16 bits. */
private fun spread(bits: Int): Int {
    val byBytes = (bits or (bits shl 8)) and 0x00FF00FF
    val byFours = (byBytes or (byBytes shl 4)) and 0x0F0F0F0F
    val byPairs = (byFours or (byFours shl 2)) and 0x33333333
    val apart = (byPairs or (byPairs shl 1)) and 0x55555555
    return apart
}

/** Drops repeated corners and links the rest of the ring along the curve. */
internal fun VertexRing.updateOrder(start: Int) {
    var v = next[start]
    while (v != start) {
        if (isSame(v, next[v])) {
            v = previous[v]
            remove(next[v])
            if (v == next[v]) break
        }
        setPlace(v)
        v = next[v]
    }
    setPlace(start)
    val list = IntList()
    forEach(start) { list.add(it) }
    val rows = list.toIntArray()
    val order = IntArray(rows.size) { it }
    order.sortByKeys(LongArray(rows.size) { number[rows[it]].toLong() })
    // Corners of one cell go by their place in it, and those of one point by their number, which the first sort settled.
    order.sortByKeys(LongArray(rows.size) { (x[rows[it]].toLong() shl WORD_BITS) + y[rows[it]].toLong() })
    order.sortByKeys(LongArray(rows.size) { place[rows[it]].toLong() })
    var before = NONE
    for (i in order) {
        val row = rows[i]
        blocker[row] = NONE
        if (before != NONE) nextPlace[before] = row
        previousPlace[row] = before
        before = row
    }
    nextPlace[before] = NONE
}

internal fun VertexRing.setPlace(v: Int) {
    if (place[v] == NONE) place[v] = placeOf(x[v], y[v])
}

internal fun VertexRing.hasTwinInOrder(v: Int): Boolean =
    (nextPlace[v] != NONE && isSame(v, nextPlace[v])) || (previousPlace[v] != NONE && isSame(v, previousPlace[v]))

/** The two corners at the point of [v] that make two sound rings when they are told apart, or null. */
internal fun VertexRing.twin(v: Int): Pair<Int, Int>? {
    var a = v
    while (previousPlace[a] != NONE && isSame(previousPlace[a], v)) a = previousPlace[a]
    val b = nextPlace[a]
    val isAlone = b == NONE || !isSame(b, v)
    if (isAlone || next[a] == b || previous[a] == b) return null
    val isThird = nextPlace[b] != NONE && isSame(nextPlace[b], v)
    return if (isThird || ringArea(a, b) < 0 || ringArea(b, a) < 0) null else a to b
}
