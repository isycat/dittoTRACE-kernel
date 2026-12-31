package dittotrace.geometry

import dittotrace.maths.rounded
import kotlin.math.sqrt

/** A polygon set made ready for asking how near many shapes are to it. The set must not change while this is in use. */
class AreaIndex(val area: PolygonSet) {
    val box: Box = area.box
    private val rows = RowIndex(area)
    private val ends = PointList()
    private val sides: BoxTree

    init {
        val boxes = ArrayList<Box>()
        for (polygon in area.polygons) {
            for (line in polygon.contours) {
                for (i in 0 until line.segmentCount) {
                    val side = line.segment(i)
                    ends.add(side.a)
                    ends.add(side.b)
                    boxes += Box.ofCorners(side.a, side.b)
                }
            }
        }
        sides = BoxTree.of(boxes)
    }

    fun contains(p: Point, accuracy: Int = 0): Boolean = rows.contains(p, accuracy)

    /** Whether [shape] lies wholly in the area, touching no side of it. */
    fun holds(shape: Shape): Boolean = rows.holds(shape)

    /** Whether [shape] touches the area. */
    fun meets(shape: Shape): Boolean = rows.meets(shape)

    /** Whether [shape] is nearer than [clearance] to the area or touches it. [contact] takes how near, and where on the shape. */
    fun collides(shape: Shape, clearance: Int, contact: Contact): Boolean {
        contact.distance = Int.MAX_VALUE
        if (clearance <= 0) return meets(shape) && collides(shape, 1, contact)
        val trial = Contact()
        if (shape is CompoundShape) shape.parts.forEach { near(it, clearance, contact, trial) } else near(shape, clearance, contact, trial)
        return contact.distance != Int.MAX_VALUE
    }

    /** Whether [other] is nearer than [clearance] to this area or touches it. [contact] takes how near, and where on [other]. */
    fun collides(other: AreaIndex, clearance: Int, contact: Contact): Boolean {
        contact.distance = Int.MAX_VALUE
        if (!other.box.inflated(clearance).intersects(box)) return false
        offerSides(other, clearance, contact)
        if (contact.distance != Int.MAX_VALUE) return true
        val inside = cornerInside(other) ?: other.cornerInside(this)
        if (inside != null) {
            contact.distance = 0
            contact.at = inside
        }
        return inside != null
    }

    /** Puts the nearest places of two sides into [contact] where they are closer than [clearance]. */
    private fun offerSides(other: AreaIndex, clearance: Int, contact: Contact) {
        val pair = NearestPair()
        other.sides.any(box.inflated(clearance)) { its ->
            val side = other.side(its)
            sides.forEach(Box.ofCorners(side.a, side.b).inflated(minOf(clearance, contact.distance))) { ours ->
                side.nearestPoints(side(ours), pair)
                val distance = sqrt(pair.squaredDistance.toDouble()).rounded()
                if (distance < clearance && distance < contact.distance) {
                    contact.distance = distance
                    contact.at = pair.first
                }
            }
            contact.distance == 0
        }
    }

    /** The first corner of a polygon of [other] that is inside this area. */
    private fun cornerInside(other: AreaIndex): Point? = other.area.polygons.firstOrNull { rows.contains(it.outline[0]) }?.outline?.get(0)

    private fun side(i: Int) = Segment(ends[2 * i], ends[2 * i + 1])

    private fun near(shape: Shape, clearance: Int, contact: Contact, trial: Contact) {
        if (contact.distance == 0 || !shape.box.inflated(clearance).intersects(box)) return
        sides.any(shape.box.inflated(clearance)) { i ->
            val reach = minOf(clearance, contact.distance)
            if (shape.collides(side(i), reach, trial) && trial.distance < contact.distance) {
                contact.distance = trial.distance
                contact.at = trial.at
            }
            contact.distance == 0
        }
        if (contact.distance == 0) return
        val inside = if (shape is PolygonSet) {
            shape.polygons.firstOrNull { rows.contains(it.outline[0]) }?.outline?.get(0)
        } else {
            shape.somePlace().takeIf(rows::contains)
        } ?: return
        contact.distance = 0
        contact.at = inside
    }
}

/** A point of the shape itself, where it has one that is easy to tell. */
internal fun Shape.somePlace(): Point = when (this) {
    is ThickSegment -> segment.a
    is Arc -> start
    is Ellipse -> start
    is Polyline -> this[0]
    is PolygonSet -> polygons[0].outline[0]
    else -> center
}
