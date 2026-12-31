package dittotrace.geometry

private const val Y_SIGN = 0x80000000L

fun PointList.insert(index: Int, point: Point) {
    ensureRoom(1)
    items.copyInto(items, index + 1, index, size)
    items[index] = point.packed
    size++
}

fun PointList.removeLast() {
    size--
}

fun PointList.removeAt(index: Int) = removeRange(index, index + 1)

fun PointList.clear() {
    size = 0
}

fun PointList.reverse() = items.reverse(0, size)

/** Moves the first [count] points to the end. */
fun PointList.rotateLeft(count: Int) {
    if (count == 0 || size == 0) return
    items.reverse(0, count)
    items.reverse(count, size)
    items.reverse(0, size)
}

/** Sorts by x, then by y. */
fun PointList.sort() {
    // Flipping the sign bit of y orders the packed words as the points are ordered.
    for (i in 0 until size) items[i] = items[i] xor Y_SIGN
    items.sort(0, size)
    for (i in 0 until size) items[i] = items[i] xor Y_SIGN
}

fun PointList.insertAll(index: Int, other: PointList, from: Int = 0, to: Int = other.size) {
    val count = to - from
    ensureRoom(count)
    items.copyInto(items, index + count, index, size)
    other.items.copyInto(items, index, from, to)
    size += count
}
