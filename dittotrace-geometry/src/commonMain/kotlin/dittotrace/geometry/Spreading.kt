package dittotrace.geometry

import dittotrace.maths.rounded

/** How far each of a row of items moves so that the gaps between them are equal. The first and the last stay. */
fun movesForEqualGaps(starts: IntArray, ends: IntArray): IntArray {
    val moves = IntArray(starts.size)
    if (starts.size < LEAST_ITEMS) return moves
    val inner = 1 until starts.lastIndex
    val gap = (starts.last() - ends.first() - inner.sumOf { ends[it] - starts[it] }) / (starts.size - 1).toDouble()
    var filled = ends.first()
    for (i in inner) {
        // The gaps are multiplied, not added up, so that rounding does not add up either.
        moves[i] = filled - starts[i] + (i * gap).rounded()
        filled += ends[i] - starts[i]
    }
    return moves
}

/** How far each of a row of points moves so that they are equally far apart. The first and the last stay. */
fun movesForEqualSteps(positions: IntArray): IntArray {
    val moves = IntArray(positions.size)
    if (positions.size < LEAST_ITEMS) return moves
    val step = (positions.last() - positions.first()) / (positions.size - 1).toDouble()
    for (i in 1 until positions.lastIndex) moves[i] = positions.first() + (i * step).rounded() - positions[i]
    return moves
}

private const val LEAST_ITEMS = 3
