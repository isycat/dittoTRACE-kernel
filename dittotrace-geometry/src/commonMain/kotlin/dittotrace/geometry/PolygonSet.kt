package dittotrace.geometry

import dittotrace.maths.rounded
import dittotrace.maths.roundedToLong
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.sqrt

/** An outline and the holes in it, as closed lines: the first of [contours] is the outline. */
class Polygon(val contours: MutableList<Polyline>) {
    constructor(outline: Polyline) : this(mutableListOf(outline))

    val outline: Polyline get() = contours[0]
    val holes: List<Polyline> get() = contours.subList(1, contours.size)
    val holeCount: Int get() = contours.size - 1
    val size: Int get() = contours.sumOf { it.size }

    fun copy(): Polygon = Polygon(contours.mapTo(mutableListOf()) { it.copy() })

    inline fun map(change: (Polyline) -> Polyline): Polygon = Polygon(contours.mapTo(mutableListOf()) { change(it) })

    /** Whether [p] is in the outline and in no hole. */
    fun contains(p: Point, accuracy: Int = 0): Boolean = outline.contains(p, accuracy) && holes.none { it.contains(p, 1) }

    /** Whether any point is on two places of the contours. */
    fun hasTouchingPoints(): Boolean {
        val seen = HashSet<Long>()
        contours.forEach { line -> line.points.forEach { if (!seen.add(it.packed)) return true } }
        return false
    }
}

/** A corner of a polygon set: which polygon, which of its contours (0 is the outline), and which corner of that. */
data class CornerIndex(val polygon: Int, val contour: Int, val corner: Int)

/**
 * Filled polygons with holes, that may lie apart: the shape of copper zones, pads and board outlines. The triangles that
 * cover it, which most distance checks use, are made at the first need and kept until something changes.
 */
class PolygonSet(val polygons: MutableList<Polygon> = mutableListOf()) : Shape() {
    constructor(outline: Polyline) : this(mutableListOf(Polygon(outline)))
    constructor(box: Box) : this(Polyline(PointList.of(box.corners()), closed = true))

    @Volatile
    private var mesh: Mesh? = null

    override val isSolid: Boolean get() = true
    override val parts: List<Shape> get() = triangles.flatMap { mesh -> mesh.indices.map { mesh[it] } }

    val outlineCount: Int get() = polygons.size
    fun isEmpty(): Boolean = polygons.isEmpty()
    fun isNotEmpty(): Boolean = polygons.isNotEmpty()

    fun outline(index: Int): Polyline = polygons[index].outline
    fun hole(polygon: Int, hole: Int): Polyline = polygons[polygon].contours[hole + 1]
    fun holeCount(polygon: Int): Int = polygons[polygon].holeCount
    fun hasHoles(): Boolean = polygons.any { it.holeCount > 0 }
    fun hasTouchingHoles(): Boolean = polygons.any { it.hasTouchingPoints() }

    /** The number of corners, those of holes too. */
    val cornerCount: Int get() = polygons.sumOf { it.size }

    /** The filled area. */
    val area: Double get() = polygons.sumOf { polygon -> polygon.outline.area - polygon.holes.sumOf { it.area } }

    /** The smallest box around the outlines. */
    override val box: Box get() = polygons.fold(Box.EMPTY) { box, polygon -> box.merged(polygon.outline.box) }

    val arcCount: Int get() = polygons.sumOf { polygon -> polygon.contours.sumOf { it.arcs.size } }
    val arcs: List<Arc> get() = polygons.flatMap { polygon -> polygon.contours.flatMap { it.arcs } }

    fun copy(): PolygonSet = PolygonSet(polygons.mapTo(mutableListOf()) { it.copy() })

    fun subset(from: Int, to: Int): PolygonSet = PolygonSet(polygons.subList(from, to).mapTo(mutableListOf()) { it.copy() })

    // Building.

    fun addOutline(outline: Polyline): Int {
        outline.isClosed = true
        polygons.add(Polygon(outline))
        return polygons.lastIndex
    }

    fun addHole(hole: Polyline, polygon: Int = polygons.lastIndex): Int {
        polygons[polygon].contours.add(hole)
        return polygons[polygon].holeCount - 1
    }

    fun add(other: PolygonSet) {
        other.polygons.forEach { polygons.add(it.copy()) }
    }

    fun forgetArcs() = forEachContour { it.forgetArcs() }

    inline fun forEachContour(action: (Polyline) -> Unit) = polygons.forEach { polygon -> polygon.contours.forEach(action) }

    // Corners by number, counted through all contours.

    fun cornerIndex(number: Int): CornerIndex? {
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

    fun cornerNumber(index: CornerIndex): Int? {
        val contours = polygons.getOrNull(index.polygon)?.contours ?: return null
        val contour = contours.getOrNull(index.contour) ?: return null
        if (index.corner !in contour.indices) return null
        return (0 until index.polygon).sumOf { polygons[it].size } + (0 until index.contour).sumOf { contours[it].size } + index.corner
    }

    /** The corners before and after this one in its contour. */
    fun neighbours(number: Int): Pair<Int, Int>? {
        val index = cornerIndex(number) ?: return null
        val size = contour(index).size
        val base = number - index.corner
        return base + (index.corner + size - 1) % size to base + (index.corner + 1) % size
    }

    private fun contour(index: CornerIndex) = polygons[index.polygon].contours[index.contour]
    private fun known(number: Int) = cornerIndex(number) ?: throw IndexOutOfBoundsException("corner $number of $cornerCount")

    operator fun get(index: CornerIndex): Point = contour(index)[index.corner]

    fun corner(number: Int): Point = get(known(number))

    fun setCorner(number: Int, p: Point) = setCorner(known(number), p)

    fun setCorner(index: CornerIndex, p: Point) = contour(index).setPoint(index.corner, p)

    /** Puts a corner before the one with [number], or at the end of the last outline where there is none. */
    fun insertCorner(number: Int, p: Point) {
        val index = cornerIndex(maxOf(0, number))
        if (index == null) polygons.last().outline.add(p) else contour(index).insert(index.corner, p)
    }

    fun removeCorner(number: Int) = removeCorner(known(number))

    fun removeCorner(index: CornerIndex) {
        val line = contour(index)
        // Removing alone would keep a point that two arcs share.
        if (line.isSharedPoint(index.corner)) line.setPoint(index.corner, line[index.corner])
        line.remove(index.corner)
    }

    /** Removes each corner that is at the same place as the next one, and returns how many that were. */
    fun removeRepeatedCorners(): Int {
        val repeated = mutableListOf<CornerIndex>()
        for (p in polygons.indices) {
            for ((c, line) in polygons[p].contours.withIndex()) {
                for (i in line.indices) if (line[i] == line[if (i == line.lastIndex) 0 else i + 1]) repeated.add(CornerIndex(p, c, i))
            }
        }
        repeated.asReversed().forEach { removeCorner(it) }
        return repeated.size
    }

    /** The corner nearest to [p], where it is not farther than [distance]. */
    fun cornerNear(p: Point, distance: Int = 0): CornerIndex? = nearestIndex(distance) { line, i -> line[i].squaredDistanceTo(p) }

    /** The corner that the side nearest to [p] starts from, where that side is not farther than [distance]. */
    fun sideNear(p: Point, distance: Int = 0): CornerIndex? = nearestIndex(distance) { line, i -> line.segment(i).squaredDistanceTo(p) }

    /** Among equals the last one is taken. */
    private inline fun nearestIndex(distance: Int, measure: (Polyline, Int) -> Long): CornerIndex? {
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

    // Tests and distances.

    /** Whether a filled part holds [p]; with [accuracy] also where an outline is no farther than that. */
    override fun contains(p: Point, accuracy: Int): Boolean = polygons.any { it.contains(p, accuracy) }

    /** Whether [p] is in an outline, holes or not. */
    fun isInOutline(p: Point, accuracy: Int = 0): Boolean = polygons.any { it.outline.contains(p, accuracy) }

    fun isOnEdge(p: Point, accuracy: Int = 0): Boolean = polygons.any { polygon -> polygon.contours.any { it.isOnEdge(p, accuracy) } }

    /** Whether sides of the polygon cross or touch, other than neighbours in their shared corner. */
    fun crossesItself(polygon: Int): Boolean {
        val contours = polygons[polygon].contours
        val sides = mutableListOf<Segment>()
        val places = mutableListOf<Pair<Int, Int>>()
        for ((c, line) in contours.withIndex()) {
            for (i in 0 until line.segmentCount) {
                sides.add(line.segment(i))
                places.add(c to i)
            }
        }
        val index = BoxIndex.of(sides.size) { i, put -> put(sides[i].a, sides[i].b) }
        for (i in sides.indices) {
            val (contour, number) = places[i]
            val last = contours[contour].segmentCount - 1
            val meets = index.any(Box.ofCorners(sides[i].a, sides[i].b)) { k ->
                val (otherContour, other) = places[k]
                val gap = abs(number - other)
                k > i && !(contour == otherContour && (gap == 1 || gap == last)) && sides[i].collides(sides[k], 0)
            }
            if (meets) return true
        }
        return false
    }

    fun crossesItself(): Boolean = polygons.indices.any { crossesItself(it) }

    /** The squared distance from [p] to a polygon, 0 inside it. [nearest] then holds the place in its second point. */
    fun squaredDistanceTo(p: Point, polygon: Int, nearest: NearestPair? = null): Long {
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

    fun squaredDistanceTo(segment: Segment, polygon: Int, nearest: NearestPair? = null): Long {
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

    fun nearest(p: Point): NearestPair = nearestOf { polygon, pair -> squaredDistanceTo(p, polygon, pair) }

    fun nearest(segment: Segment): NearestPair = nearestOf { polygon, pair -> squaredDistanceTo(segment, polygon, pair) }

    private inline fun nearestOf(measure: (Int, NearestPair) -> Long): NearestPair {
        val best = NearestPair()
        val here = NearestPair()
        for (i in polygons.indices) if (measure(i, here) < best.squaredDistance) best.set(here.first, here.second, here.squaredDistance)
        return best
    }

    override fun squaredDistanceTo(p: Point, outlineOnly: Boolean): Long = nearest(p).squaredDistance

    fun squaredDistanceTo(segment: Segment): Long = nearest(segment).squaredDistance

    override fun collides(segment: Segment, clearance: Int, contact: Contact?): Boolean = touches(nearest(segment), clearance, contact)

    override fun collides(p: Point, clearance: Int, contact: Contact?): Boolean = touches(nearest(p), clearance, contact)

    private fun touches(nearest: NearestPair, clearance: Int, contact: Contact?): Boolean {
        if (!isWithin(nearest.squaredDistance, clearance)) return false
        contact?.at = nearest.second
        contact?.distance = sqrt(nearest.squaredDistance.toDouble()).toInt()
        return true
    }

    // Moving.

    override fun moved(offset: Point): PolygonSet = mapped { it.moved(offset) }.also { it.mesh = validMesh()?.moved(it, offset) }
    override fun rotated(angle: Angle, center: Point): PolygonSet = mapped { it.rotated(angle, center) }
    fun mirrored(center: Point, flip: Flip): PolygonSet = mapped { it.mirrored(center, flip) }
    fun mirrored(axis: Segment): PolygonSet = mapped { it.mirrored(axis) }

    /** This set stretched away from [center]. Arcs become their straight sides. */
    fun scaled(factorX: Double, factorY: Double, center: Point): PolygonSet = mapped { line ->
        val points = PointList(line.size)
        line.points.forEach { p ->
            val x = center.x + (p.x - center.x) * factorX
            val y = center.y + (p.y - center.y) * factorY
            points.add(Point(x.rounded(), y.rounded()))
        }
        Polyline(points, line.isClosed)
    }

    private inline fun mapped(change: (Polyline) -> Polyline) = PolygonSet(polygons.mapTo(mutableListOf()) { it.map(change) })

    // Triangles.

    /** The triangles that cover this set, one mesh or more for each polygon; none where the set is too broken to cut up. */
    val triangles: List<TriangleMesh> get() = currentMesh().meshes

    /** Whether [action] returns true for any triangle whose box touches [box]. */
    internal inline fun anyTriangle(box: Box, action: (Triangle) -> Boolean): Boolean {
        val mesh = currentMesh()
        return mesh.index.any(box) { action(mesh.triangle(it)) }
    }

    /** Whether [p] is on the area. The more often this is asked of the same polygons, the faster it is than [contains]. */
    fun covers(p: Point): Boolean = anyTriangle(Box(p.x, p.y, p.x, p.y)) { it.collides(p) }

    private fun validMesh() = mesh?.takeIf { it.isOf(this) }

    @PublishedApi
    internal fun currentMesh(): Mesh = validMesh() ?: Mesh.of(this).also { mesh = it }

    /** Triangles with what they were made from, to see when they are out of date. */
    internal class Mesh private constructor(
        private val contours: List<Polyline>,
        private val changes: IntArray,
        val meshes: List<TriangleMesh>,
    ) {
        private val starts = IntArray(meshes.size + 1).also { for (i in meshes.indices) it[i + 1] = it[i] + meshes[i].size }

        val index: BoxIndex by lazy(LazyThreadSafetyMode.PUBLICATION) {
            BoxIndex.of(starts.last()) { i, put -> triangle(i).box.let { put(it.origin, it.end) } }
        }

        fun triangle(number: Int): Triangle {
            var mesh = starts.asList().binarySearch(number).let { if (it < 0) -it - 2 else it }
            while (meshes[mesh].size == 0) mesh++
            return meshes[mesh][number - starts[mesh]]
        }

        fun isOf(set: PolygonSet): Boolean {
            var i = 0
            set.forEachContour { line -> if (i >= contours.size || contours[i] !== line || changes[i++] != line.changeCount) return false }
            return i == contours.size
        }

        fun moved(set: PolygonSet, offset: Point) = of(set, meshes.map { it.moved(offset) })

        companion object {
            fun of(set: PolygonSet, meshes: List<TriangleMesh> = triangulate(set)): Mesh {
                val contours = set.polygons.flatMap { it.contours }
                return Mesh(contours, IntArray(contours.size) { contours[it].changeCount }, meshes)
            }
        }
    }

    /** A number that differs between sets with different corners, but for one chance in 2^64. */
    fun contentHash(): Long {
        var hash = HASH_SEED + polygons.size
        fun mix(value: Long) {
            hash = (hash xor value) * HASH_FACTOR
            hash = hash xor (hash ushr HASH_SHIFT)
        }
        for (polygon in polygons) {
            mix(polygon.contours.size.toLong())
            for (line in polygon.contours) {
                mix(line.size.toLong())
                line.points.forEach { mix(it.packed) }
            }
        }
        return hash
    }

    override fun addTo(target: PolygonSet, error: Int, side: ErrorSide) = target.add(this)

    /**
     * Lines with each of [slopes], [spacing] apart, over the filled parts. With a [lineLength] the lines are only that long
     * at both ends of a run.
     */
    fun hatchLines(slopes: List<Double>, spacing: Int, lineLength: Int = -1): List<Segment> {
        if (cornerCount == 0) return emptyList()
        var box = Box.EMPTY
        forEachContour { box = box.merged(it.box) }
        val lines = mutableListOf<Segment>()
        for (slope in slopes) {
            val highX = if (slope > 0) box.left else box.right
            val lowX = if (slope > 0) box.right else box.left
            val end = (box.bottom - slope * highX).roundedToLong()
            var offset = (box.top - slope * lowX).roundedToLong() / spacing * spacing
            while (offset < end) {
                addHatchLine(slope, offset, box, lineLength, lines)
                offset += spacing
            }
        }
        return lines
    }

    private fun addHatchLine(slope: Double, offset: Long, box: Box, lineLength: Int, lines: MutableList<Segment>) {
        val crossings = mutableListOf<Point>()
        forEachContour { line ->
            line.forEachSegment { side -> side.crossingWithLine(slope, offset.toDouble())?.let { if (it in box) crossings.add(it) } }
        }
        if (crossings.size > 2) crossings.sortByDescending { it.x }
        for (i in 0 until crossings.size - 1) {
            val a = crossings[i]
            val b = crossings[i + 1]
            val middle = Point(((a.x.toLong() + b.x) / 2).toInt(), ((a.y.toLong() + b.y) / 2).toInt())
            if (a == b || !contains(middle, 1)) continue
            val dx = b.x - a.x
            if (lineLength == -1 || abs(dx) < 2 * lineLength) {
                lines.add(Segment(a, b))
                continue
            }
            val run = if (dx > 0) lineLength else -lineLength
            val rise = (b.y.toDouble() - a.y) / dx
            lines.add(Segment(a, Point(a.x + run, (a.y + run * rise).rounded())))
            lines.add(Segment(b, Point(b.x - run, (b.y - run * rise).rounded())))
        }
    }

    override fun toString(): String = polygons.joinToString(prefix = "{", postfix = "}") { it.contours.joinToString(" less ") }

    private companion object {
        const val HASH_SEED = 0x68AF835DL
        const val HASH_FACTOR = -0x61c8864680b583ebL
        const val HASH_SHIFT = 32
    }
}
