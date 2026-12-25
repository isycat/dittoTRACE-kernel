package dittotrace.geometry

/** The corner nearest to [p], where it is not farther than [distance]. */
fun PolygonSet.cornerNear(p: Point, distance: Int = 0): CornerIndex? = nearestIndex(distance) { line, i -> line[i].squaredDistanceTo(p) }

/** The corner that the side nearest to [p] starts from, where that side is not farther than [distance]. */
fun PolygonSet.sideNear(p: Point, distance: Int = 0): CornerIndex? =
    nearestIndex(distance) { line, i -> line.segment(i).squaredDistanceTo(p) }

/** Among equals the last one is taken. */
private inline fun PolygonSet.nearestIndex(distance: Int, measure: (Polyline, Int) -> Long): CornerIndex? {
    var least = distance.toLong() * distance
    var nearest: CornerIndex? = null
    for (p in polygons.indices) {
        for ((c, line) in polygons[p].contours.withIndex()) {
            for (i in line.indices) {
                val squared = measure(line, i)
                if (squared > least) continue
                least = squared
                nearest = CornerIndex(p, c, i)
            }
        }
    }
    return nearest
}

/** Whether [p] is in an outline, holes or not. */
fun PolygonSet.isInOutline(p: Point, accuracy: Int = 0): Boolean = polygons.any { it.outline.contains(p, accuracy) }

fun PolygonSet.isOnEdge(p: Point, accuracy: Int = 0): Boolean = polygons.any { polygon ->
    polygon.contours.any { it.isOnEdge(p, accuracy) }
}

/** The squared distance from [p] to a polygon, 0 inside it. [nearest] then holds the place in its second point. */
fun PolygonSet.squaredDistanceTo(p: Point, polygon: Int, nearest: NearestPair? = null): Long {
    val shape = polygons[polygon]
    if (shape.contains(p, 1)) {
        nearest?.set(p, p, 0)
        return 0
    }
    val best = NearestPair()
    shape.contours.forEach { it.offerNearest(p, best) }
    nearest?.set(best.first, best.second, best.squaredDistance)
    return best.squaredDistance
}

fun PolygonSet.squaredDistanceTo(segment: Segment, polygon: Int, nearest: NearestPair? = null): Long {
    val shape = polygons[polygon]
    if (shape.contains(segment.a, 1) && shape.contains(segment.b, 1)) {
        nearest?.set(segment.center, segment.center, 0)
        return 0
    }
    val best = NearestPair()
    shape.contours.forEach { it.offerNearest(segment, best) }
    nearest?.set(best.first, best.second, best.squaredDistance)
    return best.squaredDistance
}

fun PolygonSet.squaredDistanceTo(segment: Segment): Long = nearest(segment).squaredDistance

fun PolygonSet.nearest(p: Point): NearestPair = nearestOf { polygon, pair -> squaredDistanceTo(p, polygon, pair) }

fun PolygonSet.nearest(segment: Segment): NearestPair = nearestOf { polygon, pair -> squaredDistanceTo(segment, polygon, pair) }

private inline fun PolygonSet.nearestOf(measure: (Int, NearestPair) -> Long): NearestPair {
    val best = NearestPair()
    val here = NearestPair()
    for (i in polygons.indices) if (measure(i, here) < best.squaredDistance) best.set(here.first, here.second, here.squaredDistance)
    return best
}
