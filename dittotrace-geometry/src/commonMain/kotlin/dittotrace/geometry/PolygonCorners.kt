package dittotrace.geometry

fun PolygonSet.cornerIndex(number: Int): CornerIndex? {
    var left = number
    if (left < 0) return null
    for (p in polygons.indices) {
        for (c in polygons[p].contours.indices) {
            val size = polygons[p].contours[c].size
            if (left < size) return CornerIndex(p, c, left)
            left -= size
        }
    }
    return null
}

fun PolygonSet.cornerNumber(index: CornerIndex): Int? {
    val contours = polygons.getOrNull(index.polygon)?.contours ?: return null
    val contour = contours.getOrNull(index.contour) ?: return null
    if (index.corner !in contour.indices) return null
    return (0 until index.polygon).sumOf { polygons[it].size } + (0 until index.contour).sumOf { contours[it].size } + index.corner
}

/** The corners before and after this one in its contour. */
fun PolygonSet.neighbours(number: Int): Pair<Int, Int>? {
    val index = cornerIndex(number) ?: return null
    val size = contour(index).size
    val base = number - index.corner
    return base + (index.corner + size - 1) % size to base + (index.corner + 1) % size
}

fun PolygonSet.corner(number: Int): Point = get(known(number))

fun PolygonSet.setCorner(number: Int, p: Point) = setCorner(known(number), p)

fun PolygonSet.setCorner(index: CornerIndex, p: Point) = contour(index).setPoint(index.corner, p)

/** Puts a corner before the one with [number], or at the end of the last outline where there is none. */
fun PolygonSet.insertCorner(number: Int, p: Point) {
    val index = cornerIndex(maxOf(0, number))
    if (index == null) polygons.last().outline.add(p) else contour(index).insert(index.corner, p)
}

fun PolygonSet.removeCorner(number: Int) = removeCorner(known(number))

fun PolygonSet.removeCorner(index: CornerIndex) {
    val line = contour(index)
    // Removing alone would keep a point that two arcs share.
    if (line.isSharedPoint(index.corner)) line.setPoint(index.corner, line[index.corner])
    line.remove(index.corner)
}

/** Removes each corner that is at the same place as the next one, and returns how many that were. */
fun PolygonSet.removeRepeatedCorners(): Int {
    val repeated = mutableListOf<CornerIndex>()
    for (p in polygons.indices) {
        for ((c, line) in polygons[p].contours.withIndex()) {
            for (i in line.indices) if (line[i] == line[if (i == line.lastIndex) 0 else i + 1]) repeated.add(CornerIndex(p, c, i))
        }
    }
    repeated.asReversed().forEach { removeCorner(it) }
    return repeated.size
}

private fun PolygonSet.known(number: Int) = cornerIndex(number) ?: throw IndexOutOfBoundsException("corner $number of $cornerCount")
