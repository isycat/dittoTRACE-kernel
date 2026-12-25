package dittotrace.routing

import dittotrace.geometry.Arc
import dittotrace.geometry.Circle
import dittotrace.geometry.CompoundShape
import dittotrace.geometry.Contact
import dittotrace.geometry.Disc
import dittotrace.geometry.NoShape
import dittotrace.geometry.Point
import dittotrace.geometry.Polyline
import dittotrace.geometry.Rectangle
import dittotrace.geometry.Segment
import dittotrace.geometry.Shape
import dittotrace.geometry.SimplePolygon
import dittotrace.geometry.ThickSegment
import dittotrace.geometry.corners
import dittotrace.geometry.nearestPoints
import dittotrace.geometry.nearestSegment
import dittotrace.geometry.resized
import kotlin.math.abs
import kotlin.math.sqrt

/** The way that [circle] has to go to be [clearance] away from [shape], or null where it is already. */
fun pushOut(circle: Circle, shape: Shape, clearance: Int): Point? = when (shape) {
    is CompoundShape -> shape.parts.mapNotNull { pushOut(circle, it, clearance) }.maxByOrNull { it.squaredLength }

    is Disc -> {
        val least = clearance.toLong() + shape.radius + circle.radius
        val way = circle.center - shape.center
        val squared = way.squaredLength
        if (squared == 0L || squared < least * least) way.resized((least - sqrt(squared.toDouble()) + ROUNDING_ROOM).toInt()) else null
    }

    is Rectangle -> if (shape.cornerRadius > 0) shape.outline().push(circle, clearance) else shape.push(circle, clearance)

    is ThickSegment -> shape.push(circle, clearance)

    is Arc -> if (shape.isFlat) {
        ThickSegment(
            Segment(shape.start, shape.end),
            shape.width,
        ).push(circle, clearance)
    } else {
        shape.push(circle, clearance)
    }

    is Polyline -> shape.push(circle, clearance)

    is SimplePolygon -> shape.outline.push(circle, clearance)

    NoShape -> null

    else -> shape.outerOutline()?.push(circle, clearance)
}

private fun ThickSegment.push(circle: Circle, clearance: Int): Point? {
    val reach = clearance + width / 2
    return if (Disc(circle).collides(segment, reach)) circle.pushedFrom(segment, reach) else null
}

private fun Circle.pushedFrom(side: Segment, clearance: Int): Point {
    val nearest = side.nearestPoint(center)
    val distance = (nearest - center).length
    val least = clearance + radius
    var push = Point.ZERO
    if (distance < least) {
        for (more in 0 until TRIES) {
            push = (center - nearest).resized(least - distance + more)
            if (side.distanceTo(center + push) >= least) break
        }
    }
    return push
}

private fun Rectangle.push(circle: Circle, clearance: Int): Point? {
    val c = circle.center
    val least = clearance + circle.radius
    val isInside = c in box
    var nearest = Point.ZERO
    var squared = Long.MAX_VALUE
    val corners = box.corners()
    for (i in corners.indices.reversed()) {
        val p = Segment(corners[(i + 1) % corners.size], corners[i]).nearestPoint(c)
        val here = (p - c).squaredLength
        if (here < squared) {
            nearest = p
            squared = here
        }
    }
    if (!isInside && squared != 0L && squared >= least.toLong() * least) return null
    val way = c - nearest
    val distance = sqrt(squared.toDouble())
    return if (isInside) -way.resized((abs(least + 1 + distance) + 1).toInt()) else way.resized((abs(least + 1 - distance) + 1).toInt())
}

private fun Arc.push(circle: Circle, clearance: Int): Point? {
    val pair = nearestPoints(Disc(circle)) ?: return null
    if (pair.squaredDistance != 0L && pair.squaredDistance >= clearance.toLong() * clearance) return null
    return (pair.second - pair.first).resized((clearance - sqrt(pair.squaredDistance.toDouble()) + ROUNDING_ROOM).toInt())
}

private fun Polyline.push(circle: Circle, clearance: Int): Point? {
    val isInside = isClosed && contains(circle.center, 0)
    val disc = Disc(circle)
    var push = Point.ZERO
    if (isInside) {
        val near = segment(nearestSegment(circle.center)).nearestPoint(circle.center)
        push = (near - circle.center) + (near - circle.center).resized(circle.radius)
    } else {
        val contact = Contact()
        val isHit = (0 until segmentCount).any { disc.collides(segment(it), clearance, contact) }
        if (!isHit) return null
    }
    for (i in 0 until segmentCount) push += Circle(circle.center + push, circle.radius).pushedFrom(segment(i), clearance)
    return push
}

private const val ROUNDING_ROOM = 3
private const val TRIES = 5

/** Where [via] is out of the way of all of [kinds], or null where none is found. Where nothing else helps it goes [lead]. */
internal fun World.clearPlace(via: RoutedVia, lead: Point, kinds: Int, mostSteps: Int): Point? {
    val search = ObstacleSearch(kinds, limit = 1, isLenient = false)
    val limit = via.diameter(via.layers.start) / 4
    var moved = via
    for (step in 0 until mostSteps) {
        val obstacle = findObstacles(moved, search).firstOrNull() ?: return moved.at
        val force = pushOut(moved, obstacle.item) ?: return null
        val isLost = step > mostSteps / 2 && force.length > limit
        moved = moved.with(at = moved.at + if (isLost) lead.resized(limit) else force)
    }
    return null
}

private fun World.pushOut(via: RoutedVia, item: RoutedItem): Point? {
    val clearance = rules.clearance(via, item, isLenient = false)
    val holeClearance = via.hole?.let { rules.clearance(it, item, isLenient = false) } ?: 0
    var most: Point? = null
    for (layer in via.shapeLayersWith(item)) {
        val shape = item.shape(layer) ?: continue
        val forHole = if (via.hole == null) null else pushOut(Circle(via.at, via.drill / 2), shape, holeClearance)
        for (force in listOf(pushOut(via.shape(layer).circle, shape, clearance), forHole)) {
            if (force != null && force.squaredLength > (most?.squaredLength ?: 0)) most = force
        }
    }
    return most
}
