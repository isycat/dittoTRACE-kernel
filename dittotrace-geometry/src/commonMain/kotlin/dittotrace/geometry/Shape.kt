package dittotrace.geometry

import kotlin.math.sqrt

/** Something with an outline that other things can be too close to. Shapes do not change, but for [Polyline] and [PolygonSet]. */
abstract class Shape {
    abstract val box: Box

    /** Whether the inside belongs to the shape. */
    abstract val isSolid: Boolean

    /** How wide the line of the shape is drawn; 0 for a filled shape. */
    open val width: Int get() = 0

    /** The simple shapes this one is made of, or none where it is simple itself. */
    open val parts: List<Shape> get() = emptyList()

    open val center: Point get() = box.center

    /**
     * Whether the shape touches [segment] or is closer to it than [clearance]. [contact] then holds how close and
     * where; asking for it costs time, because the search cannot stop at the first find.
     */
    abstract fun collides(segment: Segment, clearance: Int = 0, contact: Contact? = null): Boolean

    open fun collides(p: Point, clearance: Int = 0, contact: Contact? = null): Boolean = collides(Segment(p, p), clearance, contact)

    abstract fun moved(offset: Point): Shape

    abstract fun rotated(angle: Angle, center: Point = Point.ZERO): Shape

    /** Adds this shape to [target] as polygons whose sides are at most [error] off its curves. */
    abstract fun addTo(target: PolygonSet, error: Int, side: ErrorSide)

    fun toPolygons(error: Int, side: ErrorSide): PolygonSet = PolygonSet().also { addTo(it, error, side) }

    open fun squaredDistanceTo(p: Point, outlineOnly: Boolean = false): Long {
        val polygons = toPolygons(0, ErrorSide.INSIDE)
        return if (polygons.outlineCount < 1) Long.MAX_VALUE else polygons.outline(0).squaredDistanceTo(p, outlineOnly)
    }

    fun distanceTo(p: Point): Int = sqrt(squaredDistanceTo(p).toDouble()).toInt()

    open fun contains(p: Point, accuracy: Int = 0): Boolean {
        val polygons = toPolygons(accuracy, ErrorSide.INSIDE)
        return polygons.outlineCount >= 1 && polygons.outline(0).contains(p, accuracy)
    }

    /** The least distance to [other]. */
    fun clearanceTo(other: Shape): Int {
        val contact = Contact()
        var least = Int.MAX_VALUE
        for (mine in clearanceParts()) {
            for (its in other.clearanceParts()) {
                if (mine.collides(its, Int.MAX_VALUE / 2, contact)) least = minOf(least, contact.distance)
            }
        }
        return least
    }

    private fun clearanceParts(): List<Shape> = when {
        // The outline is enough for a distance, and has far fewer sides than the triangles.
        this is PolygonSet && outlineCount > 0 -> listOf(outline(0))
        parts.isEmpty() -> listOf(this)
        else -> parts
    }
}

/** The shape of something that has none. */
object NoShape : Shape() {
    override val box: Box get() = Box.EMPTY
    override val isSolid: Boolean get() = false

    override fun collides(segment: Segment, clearance: Int, contact: Contact?): Boolean = false
    override fun moved(offset: Point): Shape = this
    override fun rotated(angle: Angle, center: Point): Shape = this
    override fun addTo(target: PolygonSet, error: Int, side: ErrorSide) = Unit
}

/** A segment with round ends: the shape of a track. */
data class ThickSegment(val segment: Segment, override val width: Int) :
    Shape(),
    Sided {
    constructor(a: Point, b: Point, width: Int = 0) : this(Segment(a, b), width)

    override val isClosed: Boolean get() = false
    override val segmentCount: Int get() = 1
    override fun segment(index: Int): Segment = segment

    override val isSolid: Boolean get() = true
    override val center: Point get() = segment.center
    override val box: Box get() = Box.ofCorners(segment.a, segment.b).inflated(halfWidth)
    val totalLength: Int get() = segment.length + width

    /** Half the width, rounded up. */
    private val halfWidth: Int get() = (width + 1) / 2

    override fun collides(segment: Segment, clearance: Int, contact: Contact?): Boolean {
        if (segment.isPoint) return collides(segment.a, clearance, contact)
        val squared = this.segment.squaredDistanceTo(segment)
        if (!isWithin(squared, halfWidth + clearance)) return false
        if (contact != null) {
            contact.at = this.segment.nearestPoint(segment)
            contact.distance = maxOf(0, sqrt(squared.toDouble()).toInt() - halfWidth)
        }
        return true
    }

    override fun collides(p: Point, clearance: Int, contact: Contact?): Boolean {
        val squared = segment.squaredDistanceTo(p)
        if (!isWithin(squared, halfWidth + clearance)) return false
        if (contact != null) {
            contact.at = segment.nearestPoint(p)
            contact.distance = maxOf(0, sqrt(squared.toDouble()).toInt() - halfWidth)
        }
        return true
    }

    override fun moved(offset: Point): ThickSegment = ThickSegment(segment.a + offset, segment.b + offset, width)

    override fun rotated(angle: Angle, center: Point): ThickSegment =
        ThickSegment(segment.a.rotated(center, angle), segment.b.rotated(center, angle), width)

    /** Whether the direction is within [tolerance] of a whole number of eighth turns. */
    fun is45Degree(tolerance: Angle = Angle(1.0)): Boolean {
        val rest = Angle.of(segment.a - segment.b).normalized180().degrees.rem(Angle.EIGHTH.degrees)
        return rest >= Angle.EIGHTH.degrees - tolerance.degrees || rest <= tolerance.degrees
    }

    override fun addTo(target: PolygonSet, error: Int, side: ErrorSide) = target.addOval(segment.a, segment.b, width, error, side)

    companion object {
        /** The segment that fills a box of [size] with round ends, turned about its [center]. */
        fun filling(size: Point, center: Point, rotation: Angle): ThickSegment {
            val width = minOf(size.x, size.y)
            val along = (if (size.x > size.y) Point(size.x - width, 0) else Point(0, size.y - width)).rotated(rotation)
            return ThickSegment(center - along / 2, center + along / 2, width)
        }
    }
}

/** A filled circle: the shape of a via or a round pad. */
data class Disc(val circle: Circle) : Shape() {
    constructor(center: Point, radius: Int) : this(Circle(center, radius))

    val radius: Int get() = circle.radius
    override val center: Point get() = circle.center
    override val isSolid: Boolean get() = true
    override val box: Box get() = Box(center.x, center.y, center.x, center.y).inflated(radius)

    override fun collides(segment: Segment, clearance: Int, contact: Contact?): Boolean {
        val nearest = segment.nearestPoint(center)
        val squared = (nearest - center).squaredLength
        if (!isWithin(squared, clearance + radius)) return false
        if (contact != null) {
            val crossings = if (squared == 0L) circle.crossings(segment) else null
            contact.at = if (crossings != null && crossings.isNotEmpty()) crossings.first() else nearest
            contact.distance = maxOf(0, sqrt(squared.toDouble()).toInt() - radius)
        }
        return true
    }

    override fun moved(offset: Point): Disc = Disc(center + offset, radius)
    override fun rotated(angle: Angle, center: Point): Disc = Disc(this.center.rotated(center, angle), radius)
    override fun addTo(target: PolygonSet, error: Int, side: ErrorSide) = target.addCircle(center, radius, error, side)
}

/** An upright rectangle, its corners rounded where [cornerRadius] is above zero. */
data class Rectangle(val origin: Point, val size: Point, val cornerRadius: Int = 0) : Shape() {
    constructor(x: Int, y: Int, width: Int, height: Int) : this(Point(x, y), Point(width, height))
    constructor(box: Box) : this(box.origin, Point(box.width.toInt(), box.height.toInt()))

    override val isSolid: Boolean get() = true
    override val box: Box get() = Box.ofSize(origin, size.x.toLong(), size.y.toLong())
    val end: Point get() = origin + size
    val diagonal: Int get() = size.length

    override fun collides(segment: Segment, clearance: Int, contact: Contact?): Boolean {
        if (cornerRadius > 0) return outline().collides(segment, clearance, contact)
        val box = box
        if (segment.a in box || segment.b in box) {
            contact?.distance = 0
            contact?.at = if (segment.a in box) segment.a else segment.b
            return true
        }
        val corners = corners()
        var least = Long.MAX_VALUE
        var nearest = Point.ZERO
        for (i in corners.indices) {
            val side = Segment(corners[i], corners[(i + 1) % corners.size])
            val squared = side.squaredDistanceTo(segment)
            if (squared > least) continue
            if (contact != null) {
                val near = side.nearestPoint(segment)
                if (squared < least || (near - segment.a).squaredLength < (nearest - segment.a).squaredLength) nearest = near
            }
            least = squared
        }
        if (!isWithin(least, clearance)) return false
        contact?.distance = sqrt(least.toDouble()).toInt()
        contact?.at = nearest
        return true
    }

    internal fun corners(): List<Point> = listOf(origin, Point(origin.x, origin.y + size.y), end, Point(origin.x + size.x, origin.y))

    /** This rectangle with its sides moved out by [distance] and its corners rounded to match. */
    fun inflated(distance: Int): Rectangle =
        Rectangle(origin - Point(distance, distance), size + Point(2 * distance, 2 * distance), cornerRadius + distance)

    /** The outline; where the corners are rounded, only its arcs are exact. */
    fun outline(error: Int = Arc.FINE_ERROR): Polyline {
        val radius = minOf(cornerRadius, size.x / 2, size.y / 2)
        val line = Polyline(closed = true)
        if (radius <= 0) {
            line.add(origin)
            line.add(origin.x + size.x, origin.y)
            line.add(end)
            line.add(origin.x, origin.y + size.y)
            return line
        }
        val across = size.x - 2 * radius
        val down = size.y - 2 * radius
        val near = origin + Point(radius, radius)
        val far = near + Point(across, down)
        fun turn(center: Point, from: Point, angle: Angle) =
            line.add(Arc.about(center, center + from * radius, angle), error / ARC_FINENESS)
        when {
            across == 0 && down == 0 -> turn(near, Point(-1, 0), Angle.FULL)
            down == 0 -> {
                line.add(near.x, origin.y)
                turn(far, Point(0, -1), Angle.HALF)
                turn(near, Point(0, 1), Angle.HALF)
            }
            across == 0 -> {
                turn(near, Point(-1, 0), Angle.HALF)
                turn(far, Point(1, 0), Angle.HALF)
            }
            else -> {
                line.add(near.x, origin.y)
                turn(Point(far.x, near.y), Point(0, -1), Angle.QUARTER)
                turn(far, Point(1, 0), Angle.QUARTER)
                turn(Point(near.x, far.y), Point(0, 1), Angle.QUARTER)
                turn(near, Point(-1, 0), Angle.QUARTER)
            }
        }
        return line
    }

    /** The same rectangle with sides that are not below zero. */
    fun normalized(): Rectangle = Rectangle(box).copy(cornerRadius = cornerRadius)

    override fun moved(offset: Point): Rectangle = copy(origin = origin + offset)

    /** The upright rectangle between two opposite corners after they are turned: right for quarter turns only. */
    override fun rotated(angle: Angle, center: Point): Rectangle =
        Rectangle(Box.ofCorners(origin.rotated(center, angle), end.rotated(center, angle))).copy(cornerRadius = cornerRadius)

    override fun addTo(target: PolygonSet, error: Int, side: ErrorSide) {
        target.addOutline(outline(error))
    }

    private companion object {
        const val ARC_FINENESS = 5
    }
}

/** Several shapes that act as one. A compound shape put into another is taken apart. */
class CompoundShape(shapes: List<Shape>) : Shape() {
    override val parts: List<Shape> = shapes.flatMap { if (it is CompoundShape) it.parts else listOf(it) }
    override val isSolid: Boolean get() = true
    override val box: Box = parts.fold(Box.EMPTY) { box, part -> box.merged(part.box) }

    override fun collides(segment: Segment, clearance: Int, contact: Contact?): Boolean {
        if (contact == null) return parts.any { it.collides(segment, clearance) }
        var least = Int.MAX_VALUE
        var nearest = Point.ZERO
        for (part in parts) {
            if (!part.collides(segment, clearance, contact)) continue
            val closer = contact.distance < least ||
                (contact.distance == least && (contact.at - segment.a).squaredLength < (nearest - segment.a).squaredLength)
            if (closer) {
                least = contact.distance
                nearest = contact.at
            }
        }
        contact.distance = least
        contact.at = nearest
        return least != Int.MAX_VALUE
    }

    override fun moved(offset: Point): CompoundShape = CompoundShape(parts.map { it.moved(offset) })
    override fun rotated(angle: Angle, center: Point): CompoundShape = CompoundShape(parts.map { it.rotated(angle, center) })
    override fun addTo(target: PolygonSet, error: Int, side: ErrorSide) = parts.forEach { it.addTo(target, error, side) }
}

/** A filled polygon with one outline and no holes. */
class SimplePolygon(outline: Polyline) :
    Shape(),
    Sided {
    val outline: Polyline = if (outline.isClosed) outline else outline.copy().also { it.isClosed = true }
    override val isClosed: Boolean get() = true
    override val segmentCount: Int get() = outline.segmentCount
    override fun segment(index: Int): Segment = outline.segment(index)

    constructor(points: List<Point>) : this(Polyline(PointList.of(points), closed = true))

    override val box: Box get() = outline.box
    override val isSolid: Boolean get() = true

    override fun collides(segment: Segment, clearance: Int, contact: Contact?): Boolean = outline.collides(segment, clearance, contact)
    override fun collides(p: Point, clearance: Int, contact: Contact?): Boolean = outline.collides(p, clearance, contact)
    override fun squaredDistanceTo(p: Point, outlineOnly: Boolean): Long = outline.squaredDistanceTo(p, outlineOnly)
    override fun contains(p: Point, accuracy: Int): Boolean = outline.contains(p, accuracy)
    override fun moved(offset: Point): SimplePolygon = SimplePolygon(outline.moved(offset))
    override fun rotated(angle: Angle, center: Point): SimplePolygon = SimplePolygon(outline.rotated(angle, center))

    override fun addTo(target: PolygonSet, error: Int, side: ErrorSide) {
        target.addOutline(outline.copy())
    }
}

/** Whether a squared distance is that of a touch, or of less than [limit]. */
internal fun isWithin(squared: Long, limit: Int): Boolean = squared == 0L || squared < limit.toLong() * limit
