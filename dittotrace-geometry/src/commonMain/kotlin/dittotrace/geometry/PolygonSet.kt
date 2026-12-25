package dittotrace.geometry

import dittotrace.maths.rounded
import kotlin.concurrent.Volatile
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

    /** The number of corners, those of holes too. */
    val cornerCount: Int get() = polygons.sumOf { it.size }

    /** The filled area. */
    val area: Double get() = polygons.sumOf { polygon -> polygon.outline.area - polygon.holes.sumOf { it.area } }

    /** The smallest box around the outlines. */
    override val box: Box get() = polygons.fold(Box.EMPTY) { box, polygon -> box.merged(polygon.outline.box) }

    val arcCount: Int get() = polygons.sumOf { polygon -> polygon.contours.sumOf { it.arcs.size } }
    val arcs: List<Arc> get() = polygons.flatMap { polygon -> polygon.contours.flatMap { it.arcs } }

    fun copy(): PolygonSet = PolygonSet(polygons.mapTo(mutableListOf()) { it.copy() })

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

    inline fun forEachContour(action: (Polyline) -> Unit) = polygons.forEach { polygon -> polygon.contours.forEach(action) }

    internal fun contour(index: CornerIndex) = polygons[index.polygon].contours[index.contour]

    operator fun get(index: CornerIndex): Point = contour(index)[index.corner]

    // Tests and distances.

    /** Whether a filled part holds [p]; with [accuracy] also where an outline is no farther than that. */
    override fun contains(p: Point, accuracy: Int): Boolean = polygons.any { it.contains(p, accuracy) }

    override fun squaredDistanceTo(p: Point, outlineOnly: Boolean): Long = nearest(p).squaredDistance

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

    internal inline fun mapped(change: (Polyline) -> Polyline) = PolygonSet(polygons.mapTo(mutableListOf()) { it.map(change) })

    // Triangles.

    /** The triangles that cover this set, one mesh or more for each polygon; none where the set is too broken to cut up. */
    val triangles: List<TriangleMesh> get() = currentMesh().meshes

    /** Whether [action] returns true for any triangle whose box touches [box]. */
    internal inline fun anyTriangle(box: Box, action: (Triangle) -> Boolean): Boolean {
        val mesh = currentMesh()
        return mesh.index.any(box) { action(mesh.triangle(it)) }
    }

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

    override fun addTo(target: PolygonSet, error: Int, side: ErrorSide) = target.add(this)

    override fun toString(): String = polygons.joinToString(prefix = "{", postfix = "}") { it.contours.joinToString(" less ") }
}

fun PolygonSet.hasHoles(): Boolean = polygons.any { it.holeCount > 0 }

fun PolygonSet.hole(polygon: Int, hole: Int): Polyline = polygons[polygon].contours[hole + 1]

fun PolygonSet.holeCount(polygon: Int): Int = polygons[polygon].holeCount

fun PolygonSet.subset(from: Int, to: Int): PolygonSet = PolygonSet(polygons.subList(from, to).mapTo(mutableListOf()) { it.copy() })

fun PolygonSet.forgetArcs() = forEachContour { it.forgetArcs() }

/** A number that differs between sets with different corners, but for one chance in 2^64. */
fun PolygonSet.contentHash(): Long {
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

fun PolygonSet.mirrored(center: Point, flip: Flip): PolygonSet = mapped { it.mirrored(center, flip) }

fun PolygonSet.mirrored(axis: Segment): PolygonSet = mapped { it.mirrored(axis) }

/** This set stretched away from [center]. Arcs become their straight sides. */
fun PolygonSet.scaled(factorX: Double, factorY: Double, center: Point): PolygonSet = mapped { line ->
    val points = PointList(line.size)
    line.points.forEach { p ->
        val x = center.x + (p.x - center.x) * factorX
        val y = center.y + (p.y - center.y) * factorY
        points.add(Point(x.rounded(), y.rounded()))
    }
    Polyline(points, line.isClosed)
}

/** Whether [p] is on the area. The more often this is asked of the same polygons, the faster it is than [contains]. */
fun PolygonSet.covers(p: Point): Boolean = anyTriangle(Box(p.x, p.y, p.x, p.y)) { it.collides(p) }

private const val HASH_SEED = 0x68AF835DL
private const val HASH_FACTOR = -0x61c8864680b583ebL
private const val HASH_SHIFT = 32
