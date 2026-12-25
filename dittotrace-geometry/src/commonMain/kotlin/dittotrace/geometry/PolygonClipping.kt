package dittotrace.geometry

import dittotrace.geometry.Polyline.Companion.NO_ARC

/** How [PolygonSet.inflate] makes the corners of its result. */
enum class CornerStyle {
    /** Sides are extended until they meet, which makes long spikes of sharp corners. */
    SPIKED,

    /** Like [SPIKED], but sharp corners are cut off. */
    CHAMFERED_ACUTE,

    /** The same as [CHAMFERED_ACUTE] in its result: neither rounds. */
    ROUNDED_ACUTE,
    CHAMFERED,

    /** The only style where the distance to the old outline is the same everywhere. */
    ROUNDED,
}

/** Makes this set its union with [other]. */
fun PolygonSet.unite(other: PolygonSet) = clip(ClipType.UNION, other)

/** Cuts [other] out of this set. */
fun PolygonSet.subtract(other: PolygonSet) = clip(ClipType.DIFFERENCE, other)

/** Keeps only what is in [other] too. */
fun PolygonSet.intersect(other: PolygonSet) = clip(ClipType.INTERSECTION, other)

/** Keeps what is in this set or in [other], but not what is in both. */
fun PolygonSet.exclude(other: PolygonSet) = clip(ClipType.XOR, other)

private fun PolygonSet.clip(type: ClipType, other: PolygonSet) {
    val arcs = ArcMarks()
    val hasArcs = arcCount > 0 || other.arcCount > 0
    val clipper = Clipper(if (hasArcs) arcs else null)
    addRings { line, isOutline ->
        if (hasArcs) arcs.add(line, isOutline, clipper::addSubject) else clipper.addSubject(line.oriented(isOutline).points)
    }
    other.addRings { line, isOutline ->
        if (hasArcs) arcs.add(line, isOutline, clipper::addClip) else clipper.addClip(line.oriented(isOutline).points)
    }
    take(clipper.tree(type, FillRule.NON_ZERO), if (hasArcs) arcs else null)
}

/** Hands on every contour. Outlines with corridors to their holes are taken apart first where they are long, which is faster. */
private inline fun PolygonSet.addRings(add: (Polyline, Boolean) -> Unit) {
    for (polygon in polygons) {
        val pieces = if (polygon.holeCount == 0) polygon.outline.withoutCorridors() else null
        if (pieces == null) {
            polygon.contours.forEachIndexed { i, line -> add(line, i == 0) }
        } else {
            // The pieces turn over with the outline they are from, so that they keep their winding among each other.
            val isTurned = polygon.outline.signedArea < 0
            pieces.forEach { add(it, (it.signedArea >= 0) != isTurned) }
        }
    }
}

private fun Polyline.withoutCorridors(): List<Polyline>? =
    if (size < LEAST_TO_TAKE_APART || arcs.isNotEmpty()) null else splitAtCorridors(points)

internal fun Polyline.oriented(isOutline: Boolean) = if ((signedArea >= 0) == isOutline) this else reversed()

internal fun PolygonSet.take(roots: List<RingNode>, marks: ArcMarks? = null) {
    polygons.clear()
    roots.forEach { take(it, marks) }
}

internal fun PolygonSet.take(outer: RingNode, marks: ArcMarks?) {
    val contours = mutableListOf(outer.path.toPolyline(marks))
    for (hole in outer.children) {
        contours.add(hole.path.toPolyline(marks))
        hole.children.forEach { take(it, marks) }
    }
    polygons.add(Polygon(contours))
}

private fun MarkedPath.toPolyline(arcs: ArcMarks?): Polyline {
    val numbers = marks ?: return Polyline(points, closed = true)
    return if (arcs == null) Polyline(points, closed = true) else arcs.restored(points, numbers)
}

/** Which arcs the points of clipped lines are on, so that whole arcs come out of a clip as arcs. */
internal class ArcMarks : CrossingMarks {
    private val arcs = mutableListOf<Arc>()
    private val firstArcs = IntList()
    private val secondArcs = IntList()

    fun add(contour: Polyline, isOutline: Boolean, target: (PointList, IntList) -> Unit) {
        val line = contour.oriented(isOutline)
        val shift = arcs.size
        val marks = IntList(line.size)
        fun shifted(arc: Int) = if (arc == NO_ARC) NO_ARC else arc + shift
        for (i in line.indices) marks.add(mark(shifted(line.firstArc(i)), shifted(line.secondArc(i))))
        arcs.addAll(line.arcs)
        target(line.points, marks)
    }

    private fun mark(first: Int, second: Int): Int {
        firstArcs.add(first)
        secondArcs.add(second)
        return firstArcs.size - 1
    }

    override fun at(firstBottom: Int, firstTop: Int, secondBottom: Int, secondTop: Int): Int {
        val first = arcOf(firstBottom, firstTop)
        val second = arcOf(secondBottom, secondTop)
        return if (first != NO_ARC) mark(first, second) else mark(second, NO_ARC)
    }

    /** The arc that a side is part of. */
    private fun arcOf(bottom: Int, top: Int): Int {
        val arc = if (secondArcs[bottom] == NO_ARC) firstArcs[bottom] else secondArcs[bottom]
        if (arc == NO_ARC) return NO_ARC
        val end = if (secondArcs[top] == NO_ARC || (arc > 0 && secondArcs[top] != arc)) firstArcs[top] else secondArcs[top]
        return if (arc == end) arc else NO_ARC
    }

    fun restored(points: PointList, marks: IntList): Polyline = Polyline.ofMarked(
        points,
        IntArray(points.size) { firstArcs[marks[it]] },
        IntArray(points.size) { secondArcs[marks[it]] },
        arcs,
    )
}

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

private const val LEAST_TO_TAKE_APART = 1024
