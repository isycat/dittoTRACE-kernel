package dittotrace.geometry

import dittotrace.maths.rescale
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Makes each polygon one outline without holes: a corridor without width goes from every hole to the side on its left. With
 * [simplifyFirst] overlaps are joined before.
 */
fun PolygonSet.fracture(simplifyFirst: Boolean = true) {
    if (simplifyFirst) simplify()
    for (polygon in polygons) {
        if (polygon.holeCount == 0) continue
        val outline = Fracture(polygon).run() ?: continue
        polygon.contours.clear()
        polygon.contours.add(outline)
    }
}

/** Undoes [fracture]. Arcs become their straight sides. */
fun PolygonSet.unfracture() {
    for (polygon in polygons) {
        val line = polygon.outline.copy()
        line.simplify()
        line.forgetArcs()
        polygon.contours.clear()
        polygon.contours.add(line)
        val rings = splitAtCorridors(line.points)
        if (rings.isNullOrEmpty()) continue
        val largest = rings.indices.maxBy { rings[it].area }
        polygon.contours.clear()
        polygon.contours.addAll(rings)
        polygon.contours[0] = rings[largest].also { polygon.contours[largest] = rings[0] }
    }
    simplify()
}

fun PolygonSet.inflateWithCorridors(amount: Int, style: CornerStyle, error: Int) {
    unfracture()
    inflate(amount, style, error)
    fracture()
}

/**
 * Joins the holes of one polygon to its outline, from left to right. The sides are rows of arrays, linked in the order of
 * the result, and every hole finds the side on its left by the horizontal stripe it is in.
 */
private class Fracture(private val polygon: Polygon) {
    private val room = polygon.size + 3 * polygon.holeCount
    private val from = LongArray(room)
    private val to = LongArray(room)
    private val next = IntArray(room)
    private val sides = StripedSides(polygon, room)

    /** The one outline, or null where a hole has nothing on its left. */
    fun run(): Polyline? {
        val holes = polygon.holes.filter { it.isNotEmpty() }
        val order = holes.sortedWith(compareBy({ it.box.left }, { it.box.top }))
        var row = addRing(polygon.outline.points, 0)
        sides.add(0, row, from, to)
        for (hole in order) {
            val first = row
            row = addRing(hole.points, first)
            val leftmost = first + hole.points.indices.minBy { hole.points[it].x }
            if (!bridge(leftmost, row)) return null
            row += 3
            sides.add(first, row, from, to)
        }
        val points = PointList(row)
        var i = 0
        do {
            points.add(Point(from[i]))
            i = next[i]
        } while (i != 0)
        val outline = Polyline(width = polygon.outline.width)
        points.forEach { outline.add(it) }
        outline.isClosed = true
        return outline
    }

    private fun addRing(points: PointList, first: Int): Int {
        for (i in points.indices) {
            val last = i == points.lastIndex
            from[first + i] = points[i].packed
            to[first + i] = points[if (last) 0 else i + 1].packed
            next[first + i] = if (last) first else first + i + 1
        }
        return first + points.size
    }

    /** Splits the side on the left of the start of [hole] and links the hole in between, with three new sides. */
    private fun bridge(hole: Int, row: Int): Boolean {
        val start = Point(from[hole])
        var least = Long.MAX_VALUE
        var nearest = -1
        sides.forEachAt(start.y) { side ->
            val a = Point(from[side])
            val b = Point(to[side])
            val distance = start.x.toLong() - crossingX(a, b, start.y)
            if (start.y in minOf(a.y, b.y)..maxOf(a.y, b.y) && distance >= 0 &&
                (distance < least || (distance == least && side < nearest))
            ) {
                least = distance
                nearest = side
            }
        }
        if (nearest < 0) return false
        val at = Point((start.x - least).toInt(), start.y).packed
        val out = row
        val back = row + 1
        val rest = row + 2
        var last = hole
        while (next[last] != hole) last = next[last]
        link(out, at, start.packed, hole)
        link(back, start.packed, at, rest)
        link(rest, at, to[nearest], next[nearest])
        to[nearest] = at
        next[nearest] = out
        next[last] = back
        return true
    }

    private fun link(row: Int, a: Long, b: Long, after: Int) {
        from[row] = a
        to[row] = b
        next[row] = after
    }

    private fun crossingX(a: Point, b: Point, y: Int): Int =
        if (a.y == b.y) maxOf(a.x, b.x) else a.x + rescale(b.x - a.x, y - a.y, b.y - a.y)
}

/** Sides by the horizontal stripes they go through; those through many stripes are in a list of their own. */
private class StripedSides(polygon: Polygon, sideCount: Int) {
    private val box = polygon.contours.fold(Box.EMPTY) { box, line -> box.merged(line.points.box) }
    private val stripes = if (polygon.holeCount < LEAST_HOLES) 1 else sqrt(sideCount.toDouble()).toInt().coerceIn(1, MOST_STRIPES)
    private val heads = IntArray(stripes + 1) { -1 }
    private val sides = IntList(sideCount)
    private val links = IntList(sideCount)

    private fun stripeOf(y: Int): Int = ((y.toLong() - box.top) * stripes / (box.height + 1)).toInt()

    fun add(first: Int, end: Int, from: LongArray, to: LongArray) {
        for (side in first until end) {
            val a = stripeOf(Point(from[side]).y)
            val b = stripeOf(Point(to[side]).y)
            if (abs(a - b) >= MOST_SPANNED) put(side, stripes) else for (stripe in minOf(a, b)..maxOf(a, b)) put(side, stripe)
        }
    }

    private fun put(side: Int, stripe: Int) {
        sides.add(side)
        links.add(heads[stripe])
        heads[stripe] = sides.size - 1
    }

    inline fun forEachAt(y: Int, action: (Int) -> Unit) {
        for (stripe in intArrayOf(stripeOf(y), stripes)) {
            var node = heads[stripe]
            while (node >= 0) {
                action(sides[node])
                node = links[node]
            }
        }
    }

    private companion object {
        const val LEAST_HOLES = 8
        const val MOST_STRIPES = 65536
        const val MOST_SPANNED = 8
    }
}

/**
 * Takes a closed ring apart at its corridors: pairs of sides between the same two points that go opposite ways. Null where
 * there are none, or where they do not pair up to whole rings.
 */
internal fun splitAtCorridors(points: PointList): List<Polyline>? {
    val count = points.size
    val partner = pairedSides(points) ?: return null
    fun after(side: Int): Int {
        var next = (side + 1) % count
        var steps = 0
        while (partner[next] >= 0) {
            if (steps++ > count) return -1
            next = (partner[next] + 1) % count
        }
        return next
    }
    val isDone = BooleanArray(count)
    val rings = mutableListOf<Polyline>()
    for (start in 0 until count) {
        if (isDone[start] || partner[start] >= 0) continue
        val ring = PointList()
        var side = start
        do {
            if (side < 0 || isDone[side]) return null
            isDone[side] = true
            ring.add(points[side])
            side = after(side)
        } while (side != start)
        if (ring.size >= 3) rings.add(Polyline(ring, closed = true))
    }
    return rings
}

/** For each side the one that goes back over it, or -1. Null where no side has one. */
private fun pairedSides(points: PointList): IntArray? {
    val count = points.size
    val partner = IntArray(count) { -1 }
    // A table by the two ends of a side, whichever comes first. The sides that wait in one slot all go the same way, since
    // one that goes the other way takes a partner from there.
    var room = 2
    while (room < 2 * count) room *= 2
    val keys = IntArray(room) { -1 }
    val waiting = IntArray(room) { -1 }
    val nextWaiting = IntArray(count)
    fun end(side: Int) = points[if (side + 1 == count) 0 else side + 1]
    var isAnyPaired = false
    for (side in 0 until count) {
        val a = points[side]
        val b = end(side)
        if (a == b) continue
        val mixed = (a.packed xor b.packed) * HASH_FACTOR + (a.packed + b.packed)
        var slot = (mixed xor (mixed ushr WORD_BITS)).toInt() and (room - 1)
        while (keys[slot] >= 0) {
            val key = keys[slot]
            if ((points[key] == a && end(key) == b) || (points[key] == b && end(key) == a)) break
            slot = (slot + 1) and (room - 1)
        }
        val other = waiting[slot]
        if (other >= 0 && points[other] == b) {
            waiting[slot] = nextWaiting[other]
            partner[side] = other
            partner[other] = side
            isAnyPaired = true
        } else {
            if (keys[slot] < 0) keys[slot] = side
            nextWaiting[side] = other
            waiting[slot] = side
        }
    }
    return if (isAnyPaired) partner else null
}

private const val HASH_FACTOR = -0x61c8864680b583ebL

/**
 * Splits outlines where two of their sides lie on each other with nothing filled on either side: a waist without width,
 * which a clip would leave in place.
 */
internal fun PolygonSet.splitAtWaists() {
    // Outlines are added on the way.
    var i = 0
    while (i < polygons.size) {
        while (true) {
            val points = polygons[i].outline.points
            val (first, second) = findWaist(points) ?: break
            val count = points.size
            polygons[i].contours[0] = points.ring((first + 1) % count, second)
            polygons.add(Polygon(points.ring((second + 1) % count, first)))
        }
        i++
    }
}

private fun PointList.ring(from: Int, to: Int): Polyline {
    val ring = PointList()
    var i = from
    ring.add(get(i))
    while (i != to) {
        i = if (i == lastIndex) 0 else i + 1
        ring.add(get(i))
    }
    return Polyline(ring, closed = true)
}

private fun PolygonSet.findWaist(points: PointList): Pair<Int, Int>? {
    val count = points.size
    if (count < 4) return null
    fun side(index: Int) = Segment(points[index], points[if (index + 1 == count) 0 else index + 1])
    fun areWaist(first: Int, second: Int): Boolean {
        // Each pair is found from its first side.
        if (second <= first + 1 || (first == 0 && second == count - 1)) return false
        val mine = side(first)
        val its = side(second)
        return its != mine && its != mine.reversed && mine.isNearlyInLineWith(its, WAIST_TOLERANCE) && isWaist(mine, its)
    }
    if (count <= FEW_SIDES) {
        for (i in 0 until count) {
            val mine = side(i)
            val box = Box.ofCorners(mine.a, mine.b)
            for (k in i + 2 until count) {
                val its = side(k)
                if (box.intersects(Box.ofCorners(its.a, its.b)) && areWaist(i, k)) return i to k
            }
        }
        return null
    }
    val index = BoxIndex.ofSides(points)
    for (i in 0 until count) {
        val mine = side(i)
        index.forEach(Box.ofCorners(mine.a, mine.b)) { k -> if (areWaist(i, k)) return i to k }
    }
    return null
}

/** Up to this many sides, comparing all of them with each other is quicker than making an index of them. */
private const val FEW_SIDES = 48

/** Whether there is nothing filled on either side of the part that two sides share. */
private fun PolygonSet.isWaist(first: Segment, second: Segment): Boolean {
    val along = first.b - first.a
    val ends = listOf(first.a, first.b, second.a, second.b)
    val isLevel = abs(along.x) >= abs(along.y)
    val order = ends.sortedWith(if (isLevel) compareBy({ it.x }, { it.y }) else compareBy({ it.y }, { it.x }))
    val shared = order[2] - order[1]
    if (shared.length <= LEAST_WAIST) return false
    val middle = (order[1] + order[2]) / 2
    val aside = shared.perpendicular.resized(ASIDE)
    return !isInOutline(middle + aside) && !isInOutline(middle - aside)
}

/** Splits outlines where a corner touches another side, so that they wind the same way on. */
internal fun PolygonSet.splitAtTouchingCorners() {
    var i = 0
    while (i < polygons.size) {
        while (true) {
            val points = polygons[i].outline.points
            val (corner, side) = findTouchingCorner(points) ?: break
            polygons[i].contours[0] = points.ring((side + 1) % points.size, corner)
            polygons.add(Polygon(points.ring(corner, side)))
        }
        i++
    }
}

private fun findTouchingCorner(points: PointList): Pair<Int, Int>? {
    val count = points.size
    if (count < 4) return null
    val halves = RingHalves(points)
    val index = BoxIndex.ofSides(points)
    for (corner in 0 until count) {
        val p = points[corner]
        val before = (corner + count - 1) % count
        index.forEach(Box.ofCorners(p, p)) { side ->
            if (side != before && side != corner) {
                val a = points[side]
                val b = points[(side + 1) % count]
                // Rounding can put a corner within a unit of a side's end; that is no touch.
                if (p != a && p != b && Segment(a, b).squaredDistanceTo(p) == 0L && halves.areAlike(corner, side)) return corner to side
            }
        }
    }
    return null
}

/** The areas on both sides of a cut through a ring, from sums made once. */
private class RingHalves(private val points: PointList) {
    private val count = points.size
    private val sums: DoubleArray by lazy(LazyThreadSafetyMode.NONE) {
        DoubleArray(count + 1).also { for (i in 0 until count) it[i + 1] = it[i] + term(points[i], points[(i + 1) % count]) }
    }

    private fun term(a: Point, b: Point) = (a.x.toDouble() + b.x) * (a.y.toDouble() - b.y)

    private fun area(from: Int, to: Int): Double {
        val sum = if (from <= to) sums[to] - sums[from] else sums[count] - sums[from] + sums[to]
        return sum + term(points[to], points[from])
    }

    private fun size(from: Int, to: Int) = if (from <= to) to - from + 1 else count - from + to + 1

    /** Whether both halves wind like the whole. A corridor to a hole leaves the hole's half winding the other way. */
    fun areAlike(corner: Int, side: Int): Boolean {
        val start = (side + 1) % count
        if (size(start, corner) < 3 || size(corner, side) < 3) return false
        val isPositive = area(0, count - 1) > 0
        val first = area(start, corner)
        val second = area(corner, side)
        return first != 0.0 && second != 0.0 && (first > 0) == isPositive && (second > 0) == isPositive
    }
}

private const val WAIST_TOLERANCE = 10
private const val LEAST_WAIST = 25
private const val ASIDE = 10
