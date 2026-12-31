package dittotrace.geometry

import kotlin.math.abs

/**
 * Cuts one polygon into triangles by clipping its ears: corners whose triangle holds no other corner. Points nearer to each
 * other than [SPACING] count as one. Where ears run out, sides are divided, slivers dropped, and at last the polygon is
 * split in two.
 *
 * The points that can block an ear are found along a curve that keeps neighbours together, so an ear is found in a few steps.
 */
internal class Triangulator(private val sourceOutline: Int) {
    private val ring = VertexRing()
    private val triangles = IntList()
    private var points = PointList()
    private var ringVertices = 0

    /** Triangles over the outline less its holes, or null where the polygon cannot be cut up. */
    fun triangulate(outline: PointList, holes: List<PointList> = emptyList()): TriangleMesh? {
        points = PointList(outline.size + holes.sumOf { it.size })
        points.addAll(outline)
        holes.forEach { points.addAll(it) }
        val box = points.box
        if (box.width == 0L || box.height == 0L) return mesh()
        ring.box = box
        // A lone outline may be wound either way, and one with holes is brought into the order that joining them needs.
        var first = ring.add(outline, 0, isTurned = turnSum(outline) > 0)
        if (first == NONE || ring.next[first] == ring.previous[first]) return mesh()
        var base = outline.size
        val holeStarts = IntList()
        for (hole in holes) {
            val start = ring.add(hole, base, isTurned = turnSum(hole) <= 0)
            base += hole.size
            if (start != NONE && ring.next[start] != ring.previous[start]) holeStarts.add(start)
        }
        ringVertices = ring.size
        if (holeStarts.isNotEmpty()) first = joinHoles(first, holeStarts)
        first = ring.mergeNear(first).orElse(first)
        if (holes.isEmpty()) first = ring.removeSpikes(first).orElse(first)
        ring.updateOrder(first)
        first = ring.straighten(first).orElse(first)
        return if (clip(first, 0)) refined(mesh()) else null
    }

    private fun mesh() = TriangleMesh(points, triangles.toIntArray(), sourceOutline)

    private fun turnSum(points: PointList): Double {
        var sum = 0.0
        var before = points.last()
        points.forEach { p ->
            sum += (p.x.toDouble() - before.x) * (p.y.toDouble() + before.y)
            before = p
        }
        return sum
    }

    private fun addTriangle(a: Int, b: Int, c: Int) {
        triangles.add(ring.number[a])
        triangles.add(ring.number[b])
        triangles.add(ring.number[c])
    }

    // Holes.

    /** Makes one ring of the outline and its holes, with a bridge to each hole from the left. */
    private fun joinHoles(outer: Int, holeStarts: IntList): Int {
        val leftmost = IntArray(holeStarts.size) { h ->
            var best = holeStarts[h]
            ring.forEach(holeStarts[h]) { p ->
                if (ring.x[p] < ring.x[best] ||
                    (ring.x[p] == ring.x[best] && ring.y[p] < ring.y[best])
                ) {
                    best = p
                }
            }
            best
        }
        val order = IntArray(leftmost.size) { it }
        order.sortByKeys(LongArray(leftmost.size) { ring.x[leftmost[it]].toLong() })
        var start = outer
        for (h in order) {
            val bridge = bridgeTo(leftmost[h], start)
            if (bridge == NONE) continue
            val back = ring.split(bridge, leftmost[h])
            ring.dropRepeats(back, ring.next[back])
            start = ring.dropRepeats(bridge, ring.next[bridge])
        }
        return start
    }

    /** The corner of the outline that the leftmost corner of a hole can see. */
    private class Sight(var corner: Int, var x: Double)

    private fun bridgeTo(hole: Int, outer: Int): Int {
        val sight = lookLeft(hole, outer)
        return if (sight.corner == NONE || sight.x == ring.x[hole]) sight.corner else nearestToRay(hole, sight)
    }

    /** The side that is seen when looking left from [hole]: its right end, or the corner itself that is there. */
    private fun lookLeft(hole: Int, outer: Int): Sight {
        val hx = ring.x[hole]
        val hy = ring.y[hole]
        val sight = Sight(NONE, Double.NEGATIVE_INFINITY)
        ring.forEach(outer) { p ->
            val n = ring.next[p]
            val isLevel = ring.y[n] == ring.y[p]
            if (isLevel || hy > ring.y[p] || hy < ring.y[n]) return@forEach
            val at = ring.x[p] + (hy - ring.y[p]) * (ring.x[n] - ring.x[p]) / (ring.y[n] - ring.y[p])
            if (at > hx || at <= sight.x) return@forEach
            if (at == hx && hy == ring.y[p]) return Sight(p, hx)
            if (at == hx && hy == ring.y[n]) return Sight(n, hx)
            sight.x = at
            sight.corner = if (ring.x[p] < ring.x[n]) p else n
        }
        return sight
    }

    /** Something may be in the way of the corner in [sight]; then the one at the least angle to the ray is seen. */
    private fun nearestToRay(hole: Int, sight: Sight): Int {
        val hx = ring.x[hole]
        val hy = ring.y[hole]
        var best = sight.corner
        val corner = RealPoint(ring.x[best], ring.y[best])
        val start = RealPoint(hx, hy)
        val end = RealPoint(sight.x, hy)
        val first = if (hy < corner.y) start else end
        val last = if (hy < corner.y) end else start
        var least = Double.POSITIVE_INFINITY
        ring.forEach(best) { p ->
            val px = ring.x[p]
            val py = ring.y[p]
            if (px >= hx || px < corner.x) return@forEach
            val isInside = turn(first, corner, px, py) >= 0 && turn(corner, last, px, py) >= 0 && turn(last, first, px, py) >= 0
            val slope = abs(hy - py) / (hx - px)
            val isBetter = isInside && (slope < least || (slope == least && isNearer(p, best)))
            if (isBetter && ring.isLocallyInside(p, hole)) {
                best = p
                least = slope
            }
        }
        return best
    }

    /** Whether, of two corners at one angle to the ray, [p] is the one that is seen. */
    private fun isNearer(p: Int, best: Int) = ring.x[p] > ring.x[best] || (ring.x[p] == ring.x[best] && sectorHolds(best, p))

    private fun turn(a: RealPoint, b: RealPoint, x: Double, y: Double) = (b.x - a.x) * (y - a.y) - (b.y - a.y) * (x - a.x)

    private fun sectorHolds(m: Int, p: Int) =
        ring.area(ring.previous[m], m, ring.previous[p]) < 0 && ring.area(ring.next[p], m, ring.next[m]) < 0

    // Ears.

    private fun clip(start: Int, depth: Int): Boolean {
        val isDone = clipRing(start, depth)
        // The index of blocking corners holds for one ring only.
        ring.dropBlockers()
        return isDone
    }

    private fun clipRing(start: Int, depth: Int): Boolean {
        if (depth >= DEEPEST) return false
        var p = start
        var stop = start
        var pass = 1
        val usesBlockers = ring.hasAtLeast(start, LEAST_TO_INDEX)
        while (ring.previous[p] != ring.next[p]) {
            if (usesBlockers && !ring.hasBlockers) ring.indexBlockers(p)
            val rest = clipAt(p)
            p = rest.orElse(ring.next[p])
            if (rest != NONE) {
                stop = rest
            } else if (p == stop && ring.previous[p] != ring.next[p]) {
                // A whole round found no ear.
                ring.dropBlockers()
                // Points put in along the sides in the first pass are in line and go again here.
                val left = if (pass == 2) ring.removeFlat(p) else NONE
                if (left != NONE) {
                    p = left
                    stop = left
                } else if (++pass < LAST_PASS) {
                    divideSides(p, pass)
                } else {
                    return split(p, depth + 1) && isUsedUp(p)
                }
            }
        }
        return isUsedUp(p)
    }

    /** Cuts off an ear at [p] or two sides that cross there, and returns the corner to go on from, or [NONE]. */
    private fun clipAt(p: Int): Int {
        val ear = bestEar(p)
        if (ear != NONE) return cutEar(ear)
        val before = ring.previous[p]
        val after = ring.next[p]
        val second = ring.next[after]
        val isCrossed = !ring.isSame(before, second) && ring.crosses(before, p, after, second) &&
            ring.isLocallyInside(before, second) && ring.isLocallyInside(second, before)
        if (!isCrossed) return NONE
        addTriangle(before, p, second)
        ring.remove(after)
        ring.remove(p)
        ring.dropBlockers()
        return second
    }

    private fun cutEar(ear: Int): Int {
        val before = ring.previous[ear]
        val after = ring.next[ear]
        addTriangle(before, ear, after)
        ring.remove(ear)
        if (ring.isNewBlocker(before) || ring.isNewBlocker(after)) ring.dropBlockers()
        // One corner is passed over, so that the triangles do not all fan out from the same one.
        return ring.next[after]
    }

    /** Whether what is left of a ring is nothing, or so little that it does not matter. */
    private fun isUsedUp(p: Int): Boolean {
        if (ring.next[p] == NONE || ring.previous[p] == ring.next[p]) return true
        // Three corners that turn the wrong way are left of sides that cross.
        if (ring.previous[p] == ring.next[ring.next[p]] && ring.area(ring.previous[p], p, ring.next[p]) >= 0) return true
        return abs(ring.ringArea(p)) > LEAST_AREA
    }

    /** The better shaped of the next two corners, where they are ears. */
    private fun bestEar(start: Int): Int {
        var best = NONE
        var bestScore = -1.0
        var p = start
        repeat(LOOK_AHEAD) {
            if (ring.isEar(p) && !isTooSmall(p)) {
                val score = earScore(p)
                if (best == NONE || score > bestScore) {
                    best = p
                    bestScore = score
                }
            }
            p = ring.next[p]
        }
        return best
    }

    private fun isTooSmall(p: Int): Boolean {
        val before = ring.previous[p]
        val after = ring.next[p]
        return ring.squaredDistance(before, p) < LEAST_AREA || ring.squaredDistance(after, p) < LEAST_AREA ||
            ring.squaredDistance(before, after) < LEAST_AREA
    }

    private fun earScore(p: Int): Double {
        val before = ring.previous[p]
        val after = ring.next[p]
        val sum = ring.squaredDistance(before, p) + ring.squaredDistance(p, after) + ring.squaredDistance(after, before)
        return if (sum <= 0.0) 0.0 else abs(ring.area(before, p, after)) / sum
    }

    /** Puts points into the sides that are longer than the average, more of them with each [pass]. */
    private fun divideSides(start: Int, pass: Int) {
        val sides = IntList()
        ring.forEach(start) { sides.add(it) }
        val lengths = DoubleArray(sides.size) { ring.squaredDistance(sides[it], ring.next[sides[it]]) }
        val average = lengths.sum() / lengths.size
        for (i in lengths.indices.sortedByDescending { lengths[it] }) {
            if (lengths[i] <= average * LONGER_THAN_AVERAGE) break
            val a = sides[i]
            val b = ring.next[a]
            val divisions = (average / lengths[i] + 2 + pass).toInt()
            var last = a
            for (d in 1 until divisions) {
                val t = 1.0 / divisions * d
                val at = Point((ring.x[a] * (1.0 - t) + ring.x[b] * t).toInt(), (ring.y[a] * (1.0 - t) + ring.y[b] * t).toInt())
                points.add(at)
                last = ring.add(at, points.lastIndex, last)
            }
        }
        ring.updateOrder(start)
    }

    // Splitting.

    private fun split(start: Int, depth: Int): Boolean {
        if (ring.next[start] == NONE || ring.next[start] == ring.previous[start] ||
            ring.next[ring.next[start]] == ring.previous[start]
        ) {
            return true
        }
        // Where the ring touches itself in a point it is already two rings, which only have to be told apart.
        ring.forEach(start) { p ->
            val pair = ring.twin(p)
            if (pair != null) {
                ring.exchange(pair.first, pair.second)
                ring.updateOrder(pair.first)
                ring.updateOrder(pair.second)
                return clip(pair.first, depth) && clip(pair.second, depth)
            }
        }
        ring.forEach(start) { p ->
            var q = ring.next[ring.next[p]]
            while (q != ring.previous[p]) {
                if (ring.number[p] != ring.number[q] && isGoodSplit(p, q)) {
                    val other = ring.split(p, q)
                    ring.updateOrder(p)
                    ring.updateOrder(other)
                    return clip(p, depth) && clip(other, depth)
                }
                q = ring.next[q]
            }
        }
        return clipWhatIsLeft(start)
    }

    /** Clips every ear, however small. */
    private fun clipWhatIsLeft(start: Int): Boolean {
        var p = start
        var stop = start
        while (ring.previous[p] != ring.next[p]) {
            val after = ring.next[p]
            if (ring.isEar(p)) {
                addTriangle(ring.previous[p], p, after)
                ring.remove(p)
                p = after
                stop = after
                continue
            }
            p = after
            if (p == stop) return false
        }
        return true
    }

    private fun isGoodSplit(a: Int, b: Int): Boolean {
        if (ring.hasTwinInOrder(a) || ring.hasTwinInOrder(b)) return false
        if (ring.number[ring.next[a]] == ring.number[b] || ring.number[ring.previous[a]] == ring.number[b]) return false
        if (!ring.isLocallyInside(a, b) || !ring.isLocallyInside(b, a) || !hasExtent(a, b)) return false
        return ring.isMiddleInside(a, b) && ring.ringArea(a, b) > 0 && ring.ringArea(b, a) > 0 && !crossesRing(a, b)
    }

    /** Whether a cut between the two corners leaves something on either side. */
    private fun hasExtent(a: Int, b: Int): Boolean {
        val beforeA = ring.previous[a]
        val beforeB = ring.previous[b]
        val hasWidth = ring.area(beforeA, a, beforeB) != 0.0 || ring.area(a, beforeB, b) != 0.0
        return hasWidth ||
            (ring.isSame(a, b) && ring.area(beforeA, a, ring.next[a]) > 0 && ring.area(beforeB, b, ring.next[b]) > 0)
    }

    /** Whether the line between two corners crosses a side of the polygon as it was given. */
    private fun crossesRing(a: Int, b: Int): Boolean {
        val number = ring.number
        for (p in 0 until ringVertices) {
            val q = if (p + 1 == ringVertices) 0 else p + 1
            val sharesEnd = number[p] == number[a] || number[p] == number[b] || number[q] == number[a] || number[q] == number[b]
            if (!sharesEnd && ring.crosses(p, q, a, b)) return true
        }
        return false
    }

    private companion object {
        const val DEEPEST = 64
        const val LAST_PASS = 4
        const val LOOK_AHEAD = 2
        const val LEAST_TO_INDEX = 8192
        const val LEAST_AREA = 1000.0
        const val LONGER_THAN_AVERAGE = 1.1
    }
}
