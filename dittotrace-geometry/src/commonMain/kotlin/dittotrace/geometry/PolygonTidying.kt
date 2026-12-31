package dittotrace.geometry

/** Joins what overlaps and removes corners and loops without area. */
fun PolygonSet.simplify() {
    splitAtWaists()
    unite(PolygonSet())
}

/**
 * [simplify] for many small polygons, most of them far from most others: only those whose boxes touch, by way of others too,
 * are worked on together. Outlines come in the order of the first polygon that they are made from.
 */
fun PolygonSet.simplifyInParts() {
    if (polygons.size < 2) return simplify()
    val boxes = polygons.map { it.outline.box }
    val index = BoxTree.of(boxes)
    val joined = JoinedSets(polygons.size)
    for (i in boxes.indices) index.forEach(boxes[i]) { if (it > i) joined.join(i, it) }
    val groups = LinkedHashMap<Int, PolygonSet>()
    for ((i, polygon) in polygons.withIndex()) groups.getOrPut(joined.find(i)) { PolygonSet() }.polygons.add(polygon)
    polygons.clear()
    for (group in groups.values) {
        group.simplify()
        polygons.addAll(group.polygons)
    }
}

/** Removes corners that are at most [tolerance] off the line past them. */
fun PolygonSet.simplifyOutlines(tolerance: Int = 0) = forEachContour { it.simplify(tolerance) }

/** Makes a sound set of one outline that may cross itself, less its holes; returns how many outlines that gives. */
fun PolygonSet.normalize(): Int {
    val holes = PolygonSet(polygons[0].holes.asReversed().mapTo(mutableListOf()) { Polygon(it) })
    polygons[0].contours.subList(1, polygons[0].contours.size).clear()
    simplify()
    if (holes.isNotEmpty()) {
        holes.simplify()
        subtract(holes)
    }
    if (isNotEmpty()) removeRepeatedCorners()
    return outlineCount
}

/** Sorts all contours anew into outlines and holes, by which lies in which. */
fun PolygonSet.sortContours() {
    val contours = polygons.flatMap { it.contours }.filter { it.isNotEmpty() }
    val index = BoxIndex.of(contours.map { it.box })
    val around = contours.mapIndexed { i, line ->
        val found = mutableListOf<Int>()
        val start = line.first()
        index.forEach(Box.ofCorners(start, start)) { if (it != i && contours[it].contains(start)) found.add(it) }
        found
    }
    val children = List(contours.size) { mutableListOf<Int>() }
    for (i in contours.indices) around[i].firstOrNull { around[it].size == around[i].size - 1 }?.let { children[it].add(i) }
    polygons.clear()
    fun add(outline: Int) {
        val polygon = Polygon(contours[outline])
        polygons.add(polygon)
        for (hole in children[outline]) {
            polygon.contours.add(contours[hole])
            children[hole].forEach { add(it) }
        }
    }
    for (i in contours.indices) if (around[i].isEmpty()) add(i)
}
