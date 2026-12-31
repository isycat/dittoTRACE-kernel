package dittotrace.geometry

import dittotrace.maths.rounded
import dittotrace.maths.roundedToLong
import kotlin.math.sqrt

/** Something made of straight sides, which may lie around an area. */
interface Sided {
    val isClosed: Boolean
    val segmentCount: Int

    fun segment(index: Int): Segment
    fun contains(p: Point, accuracy: Int): Boolean
}

internal val Sided.arcs: List<Arc> get() = (this as? Polyline)?.arcs.orEmpty()

/** Whether a side only stands in for a part of an arc. */
internal fun Sided.isArcSide(index: Int): Boolean = this is Polyline && isArcSegment(index)

/**
 * Whether two shapes touch or are closer than [clearance]. [contact] then holds how close they are, and one place where
 * they are that close.
 */
fun Shape.collides(other: Shape, clearance: Int = 0, contact: Contact? = null): Boolean {
    if (this !is CompoundShape && other !is CompoundShape) return simpleCollides(this, other, clearance, contact)
    val mine = if (this is CompoundShape) parts else listOf(this)
    val its = if (other is CompoundShape) other.parts else listOf(other)
    if (contact == null) return mine.any { a -> its.any { b -> simpleCollides(a, b, clearance, null) } }
    val nearest = NearestContact()
    for (a in mine) {
        for (b in its) {
            nearest.offer { simpleCollides(a, b, clearance, it) }
            if (nearest.isTouch) return nearest.giveTo(contact)
        }
    }
    return nearest.giveTo(contact)
}

/** The closest of several contacts; the first of equal ones. */
private class NearestContact {
    private val trial = Contact()
    private var least = Int.MAX_VALUE
    private var at = Point.ZERO

    val isTouch: Boolean get() = least == 0

    fun isWithin(clearance: Int): Boolean = isTouch || least < clearance

    inline fun offer(test: (Contact) -> Boolean): Boolean {
        if (!test(trial)) return false
        offer(trial.distance, trial.at)
        return true
    }

    fun offer(distance: Int, place: Point) {
        if (distance >= least) return
        least = distance
        at = place
    }

    /** Whether there was any. */
    fun giveTo(contact: Contact?): Boolean {
        if (least == Int.MAX_VALUE) return false
        contact?.distance = least
        contact?.at = at
        return true
    }
}

internal fun Contact?.touch(p: Point): Boolean {
    this?.distance = 0
    this?.at = p
    return true
}

private fun simpleCollides(a: Shape, b: Shape, clearance: Int, contact: Contact?): Boolean = when {
    a === NoShape || b === NoShape -> false
    b is ThickSegment -> thickCollides(a, b, clearance, contact)
    a is ThickSegment -> thickCollides(b, a, clearance, contact)
    a is PolygonSet -> polygonsCollide(a, b, clearance, contact)
    b is PolygonSet -> polygonsCollide(b, a, clearance, contact)
    a is Ellipse -> ellipseCollides(a, b, clearance, contact)
    b is Ellipse -> ellipseCollides(b, a, clearance, contact)
    a is Arc && a.isStraight -> simpleCollides(b, ThickSegment(a.chord, a.width), clearance, contact)
    b is Arc && b.isStraight -> simpleCollides(a, ThickSegment(b.chord, b.width), clearance, contact)
    a is Disc -> discCollides(a, b, clearance, contact)
    b is Disc -> discCollides(b, a, clearance, contact)
    a is Arc -> arcCollides(a, b, clearance, contact)
    b is Arc -> arcCollides(b, a, clearance, contact)
    a is Rectangle && b is Rectangle -> rectanglesCollide(a, b, clearance, contact)
    a is Rectangle && a.cornerRadius == 0 -> rectangleCollides(a, b as Sided, clearance, contact)
    b is Rectangle && b.cornerRadius == 0 -> rectangleCollides(b, a as Sided, clearance, contact)
    else -> linesCollide(a.sided(), b.sided(), clearance, contact)
}

/** The straight sides of a shape that has some. */
private fun Shape.sided(): Sided = if (this is Rectangle) outline() else this as Sided

private fun thickCollides(shape: Shape, thick: ThickSegment, clearance: Int, contact: Contact?): Boolean {
    val half = thick.width / 2
    if (!shape.collides(thick.segment, clearance + half, contact)) return false
    if (contact != null) contact.distance = maxOf(0, contact.distance - half)
    return true
}

private fun polygonsCollide(polygons: PolygonSet, shape: Shape, clearance: Int, contact: Contact?): Boolean {
    if (shape is Disc) {
        val isHit = polygons.collides(shape.center, clearance + shape.radius, contact)
        if (isHit && contact != null) contact.distance = maxOf(0, contact.distance - shape.radius)
        return isHit
    }
    val box = if (clearance > 0) shape.box.inflated(clearance) else shape.box
    if (contact == null) return polygons.anyTriangle(box) { shape.collides(it, clearance) }
    val nearest = NearestContact()
    polygons.anyTriangle(box) { triangle ->
        nearest.offer { shape.collides(triangle, clearance, it) }
        nearest.isTouch
    }
    return nearest.giveTo(contact)
}

private fun discCollides(disc: Disc, other: Shape, clearance: Int, contact: Contact?): Boolean = when (other) {
    is Disc -> discsCollide(disc, other, clearance, contact)
    is Arc -> arcCollides(other, disc, clearance, contact)
    is Rectangle -> if (other.cornerRadius > 0) {
        discMeetsCurved(disc, other, clearance, contact)
    } else {
        discMeetsRectangle(disc, other, clearance, contact)
    }
    is Polyline -> if (other.arcs.isEmpty()) {
        linesOrDisc(
            disc,
            other,
            clearance,
            contact,
        )
    } else {
        discMeetsCurved(disc, other, clearance, contact)
    }
    else -> linesOrDisc(disc, other as Sided, clearance, contact)
}

/** The center is asked for and not the edge, so that arcs count as they are and not as the short lines drawn for them. */
private fun discMeetsCurved(disc: Disc, other: Shape, clearance: Int, contact: Contact?): Boolean {
    if (!other.collides(disc.center, clearance + disc.radius, contact)) return false
    if (contact != null) contact.distance = maxOf(0, contact.distance - disc.radius)
    return true
}

private fun discsCollide(a: Disc, b: Disc, clearance: Int, contact: Contact?): Boolean {
    val limit = clearance.toLong() + a.radius + b.radius
    val squared = (b.center - a.center).squaredLength
    if (squared != 0L && squared >= limit * limit) return false
    contact?.distance = maxOf(0, sqrt(squared.toDouble()).toInt() - a.radius - b.radius)
    contact?.at = (a.center + b.center) / 2
    return true
}

private fun discMeetsRectangle(disc: Disc, rectangle: Rectangle, clearance: Int, contact: Contact?): Boolean {
    val isInside = disc.center in rectangle.box
    if (isInside && contact == null) return true
    val corners = rectangle.corners()
    var least = Long.MAX_VALUE
    var nearest = Point.ZERO
    for (i in corners.indices) {
        val p = Segment(corners[i], corners[(i + 1) % corners.size]).nearestPoint(disc.center)
        val squared = (p - disc.center).squaredLength
        if (squared >= least) continue
        least = squared
        nearest = p
    }
    if (!isInside && !isWithin(least, clearance + disc.radius)) return false
    contact?.at = nearest
    contact?.distance = maxOf(0, sqrt(least.toDouble()).toInt() - disc.radius)
    return true
}

private fun linesOrDisc(disc: Disc, line: Sided, clearance: Int, contact: Contact?): Boolean {
    if (line.isClosed && line.contains(disc.center, 0)) return contact.touch(disc.center)
    return line.anySide(clearance, contact) { side, found -> disc.collides(side, clearance, found) }
}

private fun rectangleCollides(rectangle: Rectangle, line: Sided, clearance: Int, contact: Contact?): Boolean {
    if (line.isClosed && line.contains(rectangle.center, 0)) return contact.touch(rectangle.center)
    return line.anySide(clearance, contact) { side, found -> rectangle.collides(side, clearance, found) }
}

private fun rectanglesCollide(a: Rectangle, b: Rectangle, clearance: Int, contact: Contact?): Boolean {
    val isSimple = clearance == 0 && contact == null && a.cornerRadius == 0 && b.cornerRadius == 0
    return if (isSimple) a.box.intersects(b.box) else linesCollide(a.outline(), b.outline(), clearance, contact)
}

/**
 * Whether [test] finds a contact with any side; [contact] is then the closest. Lines collide where they are less than
 * [clearance] apart or touch: just at the clearance they do not.
 */
private inline fun Sided.anySide(clearance: Int, contact: Contact?, test: (Segment, Contact) -> Boolean): Boolean {
    val nearest = NearestContact()
    for (i in 0 until segmentCount) {
        nearest.offer { test(segment(i), it) }
        if (nearest.isTouch || (contact == null && nearest.isWithin(clearance))) break
    }
    return nearest.isWithin(clearance) && nearest.giveTo(contact)
}

private fun arcCollides(arc: Arc, other: Shape, clearance: Int, contact: Contact?): Boolean {
    if (other is Rectangle && other.cornerRadius == 0 && arc.start in other.box) return contact.touch(arc.start)
    if (other is Sided || (other is Rectangle && other.cornerRadius > 0)) return arcMeetsLine(arc, other.sided(), clearance, contact)
    val pair = NearestPair()
    when (other) {
        is Disc -> arc.nearestPoints(other.circle, pair)
        is Arc -> arc.nearestPoints(other, pair)
        else -> arc.nearestPoints(other.sided(), pair)
    }
    if (!isWithin(pair.squaredDistance, clearance)) return false
    contact?.at = (pair.first + pair.second) / 2
    contact?.distance = sqrt(pair.squaredDistance.toDouble()).rounded()
    return true
}

private fun arcMeetsLine(arc: Arc, line: Sided, clearance: Int, contact: Contact?): Boolean {
    if (line.isClosed && line.contains(arc.start, 0)) return contact.touch(arc.start)
    // A full circle is checked past the box of the arc.
    val box = if (arc.actsAsCircle(clearance)) null else arc.box.inflated(clearance)
    val nearest = NearestContact()
    for (i in 0 until line.segmentCount) {
        if (line.isArcSide(i)) continue
        val side = line.segment(i)
        if (box.misses(side)) continue
        nearest.offer { arc.collides(side, clearance, it) }
        if (nearest.isTouch || (contact == null && nearest.isWithin(clearance))) return nearest.giveTo(contact)
    }
    for (its in line.arcs) nearest.offer { arc.collides(its, clearance, it) }
    return nearest.isWithin(clearance) && nearest.giveTo(contact)
}

private fun linesCollide(a: Sided, b: Sided, clearance: Int, contact: Contact?): Boolean {
    if (startsInside(a, b)) return contact.touch(a.segment(0).a)
    if (startsInside(b, a)) return contact.touch(b.segment(0).a)
    if (contact != null) return nearestOfLines(a, b, clearance).giveTo(contact)
    val isHit = clearance >= 0 && anySidesCollide(a.straightSides(), b.straightSides(), clearance)
    return isHit || anyArcCollides(a, b, clearance) || anyArcCollides(b, a, clearance)
}

private fun startsInside(line: Sided, outline: Sided) = line.segmentCount > 0 && outline.isClosed && outline.contains(line.segment(0).a, 0)

private fun anyArcCollides(line: Sided, other: Sided, clearance: Int) = line.arcs.any { it.collides(other as Shape, clearance) }

private fun nearestOfLines(a: Sided, b: Sided, clearance: Int): NearestContact {
    val nearest = NearestContact()
    if (clearance >= 0) offerNearestSides(a.straightSides(), b.straightSides(), clearance, nearest)
    if (nearest.isTouch) return nearest
    for (arc in a.arcs) nearest.offer { arc.collides(b as Shape, clearance, it) }
    for (arc in b.arcs) nearest.offer { arc.collides(a as Shape, clearance, it) }
    return nearest
}

private fun Box?.misses(side: Segment) = this != null && !intersects(Box.ofCorners(side.a, side.b))

/** The ends of all sides that do not stand in for an arc, two by two. */
private fun Sided.straightSides(): PointList {
    val ends = PointList(2 * segmentCount)
    for (i in 0 until segmentCount) {
        if (isArcSide(i)) continue
        val side = segment(i)
        ends.add(side.a)
        ends.add(side.b)
    }
    return ends
}

private fun PointList.side(index: Int) = Segment(this[2 * index], this[2 * index + 1])

private fun indexOfSides(sides: PointList) = BoxIndex.of(sides.size / 2) { i, put -> put(sides[2 * i], sides[2 * i + 1]) }

private fun Segment.reach(clearance: Int) = Box.ofCorners(a, b).inflated(clearance)

private fun anySidesCollide(mine: PointList, its: PointList, clearance: Int): Boolean {
    val few = if (mine.size <= its.size) mine else its
    val many = if (mine.size <= its.size) its else mine
    if (few.size.toLong() * many.size < LEAST_PAIRS_FOR_INDEX) return anyPairCollides(few, many, clearance)
    // Lines that lie on each other mostly meet at once, which saves making the index.
    if (anyPairCollides(few, many, clearance, FIRST_TRIES)) return true
    val index = indexOfSides(many)
    return (0 until few.size / 2).any { i ->
        val side = few.side(i)
        index.any(side.reach(clearance)) { side.collides(many.side(it), clearance) }
    }
}

/** Whether any of the first [most] sides of each collide. */
private fun anyPairCollides(few: PointList, many: PointList, clearance: Int, most: Int = Int.MAX_VALUE): Boolean {
    for (i in 0 until minOf(few.size / 2, most)) {
        val side = few.side(i)
        for (k in 0 until minOf(many.size / 2, most)) if (side.collides(many.side(k), clearance)) return true
    }
    return false
}

/** Among equally close sides the ones that start leftmost, then topmost, are taken, so that the order of a line does not matter. */
private fun offerNearestSides(mine: PointList, its: PointList, clearance: Int, nearest: NearestContact) {
    val first = mine.sortedSides()
    val second = its.sortedSides()
    val contact = Contact()
    val index = if (mine.size.toLong() * its.size < LEAST_PAIRS_FOR_INDEX) null else indexOfSides(second)
    for (i in 0 until first.size / 2) {
        val side = first.side(i)
        var least = Int.MAX_VALUE
        var best = -1
        fun offer(k: Int) {
            if (!side.collides(second.side(k), clearance, contact)) return
            if (contact.distance > least || (contact.distance == least && k > best)) return
            least = contact.distance
            best = k
        }
        if (index == null) for (k in 0 until second.size / 2) offer(k) else index.forEach(side.reach(clearance)) { offer(it) }
        if (best >= 0) nearest.offer(least, side.nearestPoint(second.side(best)))
        if (nearest.isTouch) return
    }
}

private fun PointList.sortedSides(): PointList {
    val order = (0 until size / 2).sortedWith { i, k -> this[2 * i].compareTo(this[2 * k]) }
    val sorted = PointList(size)
    for (i in order) {
        sorted.add(this[2 * i])
        sorted.add(this[2 * i + 1])
    }
    return sorted
}

private fun ellipseCollides(ellipse: Ellipse, other: Shape, clearance: Int, contact: Contact?): Boolean = when (other) {
    is Disc -> {
        val squared = ellipse.squaredDistanceTo(other.center)
        val isHit = isWithin(squared, clearance + other.radius)
        if (isHit && contact != null) {
            contact.distance = maxOf(0, sqrt(squared.toDouble()).roundedToLong().toInt() - other.radius)
            contact.at = other.center
        }
        isHit
    }
    is Arc -> {
        val half = other.width / 2
        val line = other.toPolyline(maxOf(1, (clearance + half) / COARSENESS))
        val isHit = line.anySide(clearance + half, contact) { side, found -> ellipse.collides(side, clearance + half, found) }
        if (isHit && contact != null) contact.distance = maxOf(0, contact.distance - half)
        isHit
    }
    is Ellipse -> when {
        ellipse.contains(other.center) -> contact.touch(other.center)
        other.contains(ellipse.center) -> contact.touch(ellipse.center)
        else -> ellipseMeetsLine(ellipse, other.toPolyline(maxOf(1, clearance / COARSENESS)), clearance, contact)
    }
    else -> ellipseMeetsLine(ellipse, other.sided(), clearance, contact)
}

private fun ellipseMeetsLine(ellipse: Ellipse, line: Sided, clearance: Int, contact: Contact?): Boolean =
    line.anySide(clearance, contact) { side, found -> ellipse.collides(side, clearance, found) } ||
        (line.isClosed && line.segmentCount > 0 && line.contains(ellipse.center, 0) && contact.touch(ellipse.center))

/** Pairs of ends; each side has two. */
private const val LEAST_PAIRS_FOR_INDEX = 4L * 4096L
private const val FIRST_TRIES = 8
private const val COARSENESS = 4
