package dittotrace.geometry

fun PolygonSet.outline(index: Int): Polyline = polygons[index].outline

inline fun PolygonSet.forEachContour(action: (Polyline) -> Unit) = polygons.forEach { polygon -> polygon.contours.forEach(action) }

internal fun PolygonSet.contour(index: CornerIndex) = polygons[index.polygon].contours[index.contour]

/** Goes through all corners by the numbers of polygon, contour and corner. */
internal inline fun PolygonSet.forEachCorner(action: (Int, Int, Int) -> Unit) {
    for (p in polygons.indices) {
        val contours = polygons[p].contours
        for (c in contours.indices) for (i in contours[c].indices) action(p, c, i)
    }
}
