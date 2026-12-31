package dittotrace.geometry

import dittotrace.geometry.Polyline.Companion.NO_ARC
import dittotrace.maths.cos
import kotlin.math.PI
import kotlin.math.abs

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

private fun Polyline.oriented(isOutline: Boolean) = if ((signedArea >= 0) == isOutline) this else reversed()

private fun PolygonSet.take(roots: List<RingNode>, marks: ArcMarks? = null) {
    polygons.clear()
    roots.forEach { take(it, marks) }
}

private fun PolygonSet.take(outer: RingNode, marks: ArcMarks?) {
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
private class ArcMarks : CrossingMarks {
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

/**
 * Moves every side out by [amount], or in where it is below zero, and joins what then overlaps. The rounding of corners is
 * at most [error] off. [mergeTouching] also joins polygons that only touch, and drops corners in line with their neighbours.
 */
fun PolygonSet.inflate(amount: Int, style: CornerStyle, error: Int, mergeTouching: Boolean = false) =
    inflateBySegments(amount, arcSegmentCount(abs(amount), error, Angle.FULL), style, mergeTouching)

fun PolygonSet.deflate(amount: Int, style: CornerStyle, error: Int) = inflate(-amount, style, error)

/** [inflate] with the number of straight lines in a full turn of a rounded corner. */
fun PolygonSet.inflateBySegments(amount: Int, segments: Int, style: CornerStyle, mergeTouching: Boolean = false) {
    if (amount == 0) {
        val arcs = ArcMarks()
        val clipper = Clipper(arcs)
        forEachOffsetContour { line, isOutline -> arcs.add(line, isOutline, clipper::addSubject) }
        takeUnion(clipper, mergeTouching, arcs)
        return
    }
    val offset = offset(amount, segments, style)
    forEachOffsetContour { line, isOutline -> offset.addRing(line.oriented(isOutline).points) }
    takeOffset(offset, mergeTouching)
}

private inline fun PolygonSet.forEachOffsetContour(action: (Polyline, Boolean) -> Unit) {
    for (polygon in polygons) polygon.contours.forEachIndexed { i, line -> if (i == 0 || !isStray(polygon, line)) action(line, i == 0) }
}

/** Whether no outline as large as this hole holds any of it. Its own outline mostly does. */
private fun PolygonSet.isStray(owner: Polygon, hole: Polyline): Boolean {
    if (owner.outline.holdsPartOf(hole)) return false
    if (hole.area == 0.0) return false
    return polygons.none { it !== owner && it.outline.box.intersects(hole.box) && it.outline.holdsPartOf(hole) }
}

private fun Polyline.holdsPartOf(hole: Polyline): Boolean {
    if (area < hole.area) return false
    var isAllOnEdge = true
    hole.points.forEach { p ->
        when (points.sideOf(p)) {
            Side.INSIDE -> return true
            Side.OUTSIDE -> isAllOnEdge = false
            Side.ON -> Unit
        }
    }
    return isAllOnEdge
}

private fun offset(amount: Int, segments: Int, style: CornerStyle) = PolygonOffset(
    amount.toDouble(),
    when (style) {
        CornerStyle.SPIKED, CornerStyle.CHAMFERED_ACUTE, CornerStyle.ROUNDED_ACUTE -> JoinType.MITER
        CornerStyle.CHAMFERED -> JoinType.SQUARE
        CornerStyle.ROUNDED -> JoinType.ROUND
    },
    miterLimit = if (style == CornerStyle.SPIKED) SPIKE_LIMIT else CORNER_LIMIT,
    arcTolerance = abs(amount.toDouble()) * (1.0 - cos(PI / maxOf(segments, FEWEST_SEGMENTS))),
)

private fun PolygonSet.takeOffset(offset: PolygonOffset, mergeTouching: Boolean) {
    val clipper = Clipper()
    offset.rings.forEach { clipper.addSubject(it) }
    takeUnion(clipper, mergeTouching)
}

/** Joining a second time what the first union gives also joins what only touches. */
private fun PolygonSet.takeUnion(clipper: Clipper, mergeTouching: Boolean, arcs: ArcMarks? = null) {
    clipper.keepInLine = false
    if (!mergeTouching) {
        take(clipper.tree(ClipType.UNION, FillRule.POSITIVE), arcs)
        return
    }
    val merger = Clipper(arcs)
    merger.keepInLine = false
    clipper.paths(ClipType.UNION, FillRule.POSITIVE).forEach { merger.addSubject(it.points, it.marks) }
    take(merger.tree(ClipType.UNION, FillRule.POSITIVE), arcs)
}

/** Makes this set the strip along [line] that is [amount] wide on each side, with straight ends. */
fun PolygonSet.setToStrip(line: Polyline, amount: Int, style: CornerStyle, error: Int, mergeTouching: Boolean = false) {
    val offset = offset(abs(amount), arcSegmentCount(abs(amount), error, Angle.FULL), style)
    offset.addLine(line.oriented(true).points)
    takeOffset(offset, mergeTouching)
}

/** Makes this set the area that [lines] wind around, or with [evenOdd] the area they wind around an odd number of times. */
fun PolygonSet.setToArea(lines: List<Polyline>, evenOdd: Boolean = false) {
    val clipper = Clipper()
    lines.forEach { clipper.addSubject(it.points) }
    take(clipper.tree(ClipType.UNION, if (evenOdd) FillRule.EVEN_ODD else FillRule.NON_ZERO))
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
private const val SPIKE_LIMIT = 10.0
private const val CORNER_LIMIT = 2.0
private const val FEWEST_SEGMENTS = 6
