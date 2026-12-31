package dittotrace.geometry

fun PointList.isNotEmpty(): Boolean = size != 0

fun PointList.first(): Point = get(0)

fun PointList.last(): Point = get(size - 1)

inline fun PointList.forEach(action: (Point) -> Unit) {
    for (i in 0 until size) action(get(i))
}

/** The first index of [point], or -1. */
fun PointList.indexOf(point: Point): Int {
    for (i in 0 until size) if (items[i] == point.packed) return i
    return -1
}

operator fun PointList.contains(point: Point): Boolean = indexOf(point) >= 0

fun PointList.toList(): List<Point> = List(size) { get(it) }
