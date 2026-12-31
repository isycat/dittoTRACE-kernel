package dittotrace.geometry

/** Whether the ring at [outer] holds the ring at [inner], as far as its points tell; two of them have to agree. */
internal fun ClipRings.contains(outer: Int, inner: Int): Boolean {
    val points = pointsOf(outer)
    return containsBy(inner) { points.sideOf(it) } ?: containsCleaned(outer, inner)
}

internal fun ClipRings.contains(outer: Ring, inner: Ring): Boolean {
    val points = checkNotNull(outer.path).points
    val index = (if (points.size > ClipRings.LEAST_TO_INDEX) outer.index() else null) ?: return contains(outer.points, inner.points)
    return containsBy(inner.points) { index.locate(it) } ?: containsCleaned(outer.points, inner.points)
}

private fun ClipRings.containsCleaned(outer: Int, inner: Int): Boolean {
    val points = cleanedPoints(outer)
    val innerPoints = cleanedPoints(inner)
    var side = Side.ON
    innerPoints.forEach { p ->
        val here = points.sideOf(p)
        if (here != Side.ON) {
            if (here == side) return here == Side.INSIDE
            side = here
        }
    }
    val box = innerPoints.box
    val middle = Point(((box.left.toLong() + box.right) / 2).toInt(), ((box.top.toLong() + box.bottom) / 2).toInt())
    return side == Side.INSIDE && points.sideOf(middle) == Side.INSIDE
}

private inline fun ClipRings.containsBy(inner: Int, locate: (Point) -> Side): Boolean? {
    var side = Side.ON
    forEachPoint(inner) {
        val here = locate(point(it))
        if (here != Side.ON) {
            if (here == side) return here == Side.INSIDE
            side = here
        }
    }
    return null
}

internal fun ClipRings.pointsOf(start: Int) = PointList().also { list -> forEachPoint(start) { list.add(point(it)) } }
