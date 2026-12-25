package dittotrace.geometry

import dittotrace.maths.rounded
import kotlin.math.abs

/** Cuts a polygon set into triangles, by outline where that can be done; empty where it cannot be done at all. */
internal fun triangulate(set: PolygonSet): List<TriangleMesh> {
    set.polygons.mapIndexed { i, polygon -> triangulateDirectly(polygon, i) }.allOrNull()?.takeIf { it.isNotEmpty() }?.let { return it }
    set.polygons.mapIndexed { i, polygon ->
        triangulateFractured(PolygonSet(mutableListOf(polygon.copy())), i)
    }.allOrNull()?.let { return it }
    return triangulateFractured(set.copy(), -1)
        ?: set.polygons.flatMapIndexed { i, polygon -> triangulateInHalves(PolygonSet(mutableListOf(polygon.copy())), i) }
}

/**
 * Triangles of [set], which is cut in two until each part can be done. A part that can not and is narrower than [SPACING] has next
 * to no area and gives none.
 */
private fun triangulateInHalves(set: PolygonSet, source: Int): List<TriangleMesh> {
    if (set.polygons.isEmpty()) return emptyList()
    triangulateFractured(set.copy(), source)?.let { return it }
    val box = set.box
    if (maxOf(box.width, box.height) <= SPACING) return emptyList()
    val middle = box.center
    val halves = if (box.width >= box.height) {
        listOf(Box(box.left, box.top, middle.x, box.bottom), Box(middle.x, box.top, box.right, box.bottom))
    } else {
        listOf(Box(box.left, box.top, box.right, middle.y), Box(box.left, middle.y, box.right, box.bottom))
    }
    return halves.flatMap { half ->
        val part = set.copy()
        part.intersect(PolygonSet(Polyline(half.corners().toList(), closed = true)))
        triangulateInHalves(part, source)
    }
}

private fun List<List<TriangleMesh>?>.allOrNull(): List<TriangleMesh>? {
    val all = mutableListOf<TriangleMesh>()
    for (meshes in this) all.addAll(meshes ?: return null)
    return all.filter { it.size > 0 }
}

private fun triangulateDirectly(polygon: Polygon, source: Int): List<TriangleMesh>? {
    val points = polygon.outline.points
    if (polygon.holeCount > 0) {
        val holes = polygon.holes.map { it.points }.filter { it.isNotEmpty() }
        val mesh = Triangulator(source).triangulate(points, holes)
        return if (mesh != null) listOf(mesh) else triangulateFractured(PolygonSet(mutableListOf(polygon.copy())), source)
    }
    if (points.isEmpty()) return emptyList()
    val parts = if (leafCount(points) > 1) triangulateParts(PolygonSet(Polyline(points.copy(), closed = true)), source) else null
    return parts ?: triangulateOutline(polygon.outline, source)
}

private fun triangulateOutline(outline: Polyline, source: Int): List<TriangleMesh>? {
    val mesh = Triangulator(source).triangulate(outline.points)
    if (mesh != null && coversArea(mesh, outline.area)) return listOf(mesh)
    // Outlines that touch themselves give triangles that overlap.
    val pieces = PolygonSet(Polyline(outline.points.copy(), closed = true))
    pieces.splitAtTouchingCorners()
    return pieces.polygons.map { piece -> Triangulator(source).triangulate(piece.outline.points)?.let { listOf(it) } }.allOrNull()
}

private fun coversArea(mesh: TriangleMesh, area: Double): Boolean = area <= 0.0 || mesh.area / area in LEAST_COVER..MOST_COVER

private fun triangulateFractured(set: PolygonSet, source: Int): List<TriangleMesh>? {
    set.forgetArcs()
    set.fracture()
    set.splitAtTouchingCorners()
    return triangulateParts(set, source)
}

private fun triangulateParts(set: PolygonSet, source: Int): List<TriangleMesh>? {
    if (set.polygons.isEmpty()) return null
    val meshes = mutableListOf<TriangleMesh>()
    val waiting = ArrayDeque(set.polygons.map { it.outline })
    var isSimplified = false
    while (waiting.isNotEmpty()) {
        val outline = waiting.removeFirst()
        val parts = BalancedParts.of(outline, leafCount(outline.points))
        if (parts.size > 1) {
            waiting.addAll(0, parts)
            continue
        }
        val mesh = Triangulator(source).triangulate(outline.points)
        if (mesh != null) {
            if (mesh.size > 0) meshes.add(mesh)
            continue
        }
        if (isSimplified) return null
        isSimplified = true
        waiting.addFirst(outline)
        waiting.forEach { it.simplify(SPACING) }
    }
    return meshes
}

/** How many parts a long outline is cut into, so that each is fast to do. */
private fun leafCount(points: PointList): Int {
    var leaves = 1
    while (leaves < MOST_LEAVES && points.size / leaves > CORNERS_PER_LEAF) leaves *= 2
    return leaves
}

/** Cuts long outlines straight across into parts of about the same area. */
internal object BalancedParts {
    fun of(outline: Polyline, count: Int): List<Polyline> {
        val parts = mutableListOf(outline)
        while (parts.size < count) {
            val largest = parts.indices.maxBy { parts[it].area }
            val (first, second) = halved(parts[largest]) ?: break
            parts[largest] = first
            parts.add(second)
        }
        return parts
    }

    private fun halved(outline: Polyline): Pair<Polyline, Polyline>? {
        if (outline.area <= 0.0) return null
        val isWide = outline.box.width >= outline.box.height
        return halved(outline, isWide) ?: halved(outline, !isWide)
    }

    private fun halved(outline: Polyline, isUpright: Boolean): Pair<Polyline, Polyline>? {
        val box = outline.box
        val low = (if (isUpright) box.left else box.top) + 1L
        val high = (if (isUpright) box.right else box.bottom) - 1L
        if (high <= low) return null
        var least = MOST_IMBALANCE
        var best: Pair<Polyline, Polyline>? = null
        for (i in 1..SAMPLES) {
            val halves = cut(outline, isUpright, (low + (high - low) * i / (SAMPLES + 1)).toInt()) ?: continue
            val imbalance = abs(halves.first.area - halves.second.area) / outline.area
            if (imbalance < least || (best == null && imbalance == least)) {
                least = imbalance
                best = halves
            }
        }
        return best
    }

    private fun hasArea(part: Polyline) = part.size >= LEAST_TO_TIDY && part.area > 0.0

    /** The two parts beside a line that crosses exactly two sides, or null. */
    private fun cut(outline: Polyline, isUpright: Boolean, at: Int): Pair<Polyline, Polyline>? {
        val points = outline.points
        val sides = IntArray(2)
        val crossings = LongArray(2)
        var found = 0
        for (i in points.indices) {
            val a = points[i]
            val b = points[if (i == points.lastIndex) 0 else i + 1]
            val from = if (isUpright) a.x else a.y
            val to = if (isUpright) b.x else b.y
            if (from == to || at <= minOf(from, to) || at >= maxOf(from, to)) continue
            if (found == 2) return null
            sides[found] = i
            crossings[found++] = crossingAt(a, b, isUpright, at).packed
        }
        if (found != 2 || crossings[0] == crossings[1]) return null
        val first = part(points, sides[0], Point(crossings[0]), sides[1], Point(crossings[1]))
        val second = part(points, sides[1], Point(crossings[1]), sides[0], Point(crossings[0]))
        return if (hasArea(first) && hasArea(second)) first to second else null
    }

    /** Where a side crosses the upright or level line [at]. */
    private fun crossingAt(a: Point, b: Point, isUpright: Boolean, at: Int): Point = if (isUpright) {
        val t = (at.toDouble() - a.x) / (b.x.toDouble() - a.x)
        Point(at, (a.y + t * (b.y.toDouble() - a.y)).rounded())
    } else {
        val t = (at.toDouble() - a.y) / (b.y.toDouble() - a.y)
        Point((a.x + t * (b.x.toDouble() - a.x)).rounded(), at)
    }

    private fun part(points: PointList, fromSide: Int, from: Point, toSide: Int, to: Point): Polyline {
        val ring = PointList()
        ring.add(from)
        var i = fromSide
        while (i != toSide) {
            i = if (i == points.lastIndex) 0 else i + 1
            ring.add(points[i])
        }
        ring.add(to)
        return Polyline(ring, closed = true).also { it.removeDuplicates() }
    }

    private const val SAMPLES = 15
    private const val MOST_IMBALANCE = 0.35
}

private const val LEAST_COVER = 0.99
private const val MOST_COVER = 1.01
private const val CORNERS_PER_LEAF = 50000
private const val MOST_LEAVES = 8
