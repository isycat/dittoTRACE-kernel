package dittotrace.geometry

import dittotrace.maths.Int128
import dittotrace.maths.rounded
import dittotrace.maths.roundedToLong
import kotlin.math.abs
import kotlin.math.sqrt

/** What a clip keeps of its subject and its clip polygons. */
internal enum class ClipType { INTERSECTION, UNION, DIFFERENCE, XOR }

/** Which winding numbers count as inside. */
internal enum class FillRule { EVEN_ODD, NON_ZERO, POSITIVE }

/** Gives the mark of a new point where two marked edges cross, from the marks at the two ends of each. */
internal fun interface CrossingMarks {
    fun at(firstBottom: Int, firstTop: Int, secondBottom: Int, secondTop: Int): Int
}

/** A path with a mark for each point; the marks are all 0 where they are null. */
internal class MarkedPath(val points: PointList, val marks: IntList?)

/** A ring in the result of a clip, with the rings directly inside it. */
internal class RingNode(val path: MarkedPath, val isHole: Boolean) {
    val children = mutableListOf<RingNode>()
}

/** The points of the paths to clip, each path a circle of linked points, and the places where paths go down to a low point. */
internal class ClipInput {
    var count = 0
        private set
    var at = LongArray(FIRST_ROOM)
        private set
    var mark = IntArray(FIRST_ROOM)
        private set
    var next = IntArray(FIRST_ROOM)
        private set
    var previous = IntArray(FIRST_ROOM)
        private set
    private var flags = ByteArray(FIRST_ROOM)

    /** Points where the path turns from going down to going up; y grows downwards, so these have the largest y around. */
    val minima = IntList()

    /** For each of [minima] whether it is of a clip path and not of the subject. */
    val minimaAreClip = mutableListOf<Boolean>()

    fun isHighest(vertex: Int): Boolean = flags[vertex].toInt() and HIGHEST != 0
    fun isLowest(vertex: Int): Boolean = flags[vertex].toInt() and LOWEST != 0

    private fun ensureRoom(added: Int) {
        val needed = count + added
        if (needed <= at.size) return
        val size = maxOf(needed, at.size * 2)
        at = at.copyOf(size)
        mark = mark.copyOf(size)
        next = next.copyOf(size)
        previous = previous.copyOf(size)
        flags = flags.copyOf(size)
    }

    fun add(points: PointList, marks: IntList?, isClip: Boolean) {
        ensureRoom(points.size)
        val first = count
        var last = first - 1
        for (i in points.indices) {
            val p = points[i].packed
            if (last >= first && at[last] == p) continue
            last++
            at[last] = p
            mark[last] = marks?.get(i) ?: 0
        }
        if (last - first < 2) return
        if (at[last] == at[first]) last--
        for (v in first..last) {
            next[v] = if (v == last) first else v + 1
            previous[v] = if (v == first) last else v - 1
            flags[v] = 0
        }
        count = last + 1
        findExtremes(first, isClip)
    }

    private fun y(vertex: Int) = Point(at[vertex]).y

    private fun findExtremes(first: Int, isClip: Boolean) {
        var v = previous[first]
        while (v != first && y(v) == y(first)) v = previous[v]
        if (v == first) return
        val wasGoingUp = y(v) > y(first)
        var goingUp = wasGoingUp
        var before = first
        v = next[first]
        while (v != first) {
            if (y(v) > y(before) && goingUp) {
                setFlag(before, HIGHEST)
                goingUp = false
            } else if (y(v) < y(before) && !goingUp) {
                goingUp = true
                addMinimum(before, isClip)
            }
            before = v
            v = next[v]
        }
        if (goingUp != wasGoingUp) if (wasGoingUp) addMinimum(before, isClip) else setFlag(before, HIGHEST)
    }

    private fun setFlag(vertex: Int, flag: Int) {
        flags[vertex] = (flags[vertex].toInt() or flag).toByte()
    }

    private fun addMinimum(vertex: Int, isClip: Boolean) {
        if (isLowest(vertex)) return
        setFlag(vertex, LOWEST)
        minima.add(vertex)
        minimaAreClip.add(isClip)
    }

    private companion object {
        const val FIRST_ROOM = 64
        const val HIGHEST = 1
        const val LOWEST = 2
    }
}

/** A ring that the sweep builds. */
internal class Ring(val number: Int) {
    var owner: Ring? = null
    var frontEdge = NONE
    var backEdge = NONE

    /** One of the points, or [NONE] for a ring that was given up or joined to another. */
    var points = NONE
    var node: RingNode? = null
    var splits: MutableList<Ring>? = null
    var checkedFor: Ring? = null
    var box: Box = Box.EMPTY
    var path: MarkedPath? = null

    /** A loop split off as a twist lies inside its owner, and is pending until it is judged. */
    var isTwist = false
    var isPending = false

    /** The type the sweep closed the ring with, until a split or a new owner makes that stale. */
    var isSweepRing = false
    var isSweepOuter = false

    /** Put where the sweep has it, so that rings the sweep put beside it can have the same parent. */
    var isPlacedBySweep = false

    /** Joined to its owner before it was closed, so that the sweep has rings beside it as it has them beside its owner. */
    var isJoined = false

    /** Emptied other than by a join, so that its owner does not stand in for it. */
    var isGivenUp = false
    private var index: RingIndex? = null
    private var isIndexed = false

    fun index(): RingIndex? {
        if (!isIndexed) index = RingIndex.of(checkNotNull(path).points)
        isIndexed = true
        return index
    }

    fun giveUp() {
        points = NONE
        isGivenUp = true
    }

    val isBuilt: Boolean get() = !box.isEmpty && box.width > 0 && box.height > 0
}

internal const val NONE = -1

/** The rings of a clip: their points, their cleaning after the sweep, and which is inside which. */
internal class ClipRings(
    private val input: ClipInput,
    private val type: ClipType,
    private val fill: FillRule,
    private val keepInLine: Boolean,
    private val isTree: Boolean,
    private val marks: CrossingMarks?,
) {
    private var count = 0
    var at = LongArray(FIRST_ROOM)
        private set
    var mark = IntArray(FIRST_ROOM)
        private set
    var next = IntArray(FIRST_ROOM)
        private set
    var previous = IntArray(FIRST_ROOM)
        private set
    var ringOf = IntArray(FIRST_ROOM)
        private set
    val rings = mutableListOf<Ring>()

    fun point(op: Int): Point = Point(at[op])

    fun addRing(): Ring = Ring(rings.size).also { rings.add(it) }

    /** A new point that is linked to itself. */
    fun addPoint(p: Point, pointMark: Int, ring: Ring): Int {
        if (count == at.size) {
            at = at.copyOf(count * 2)
            mark = mark.copyOf(count * 2)
            next = next.copyOf(count * 2)
            previous = previous.copyOf(count * 2)
            ringOf = ringOf.copyOf(count * 2)
        }
        val op = count++
        at[op] = p.packed
        mark[op] = pointMark
        next[op] = op
        previous[op] = op
        ringOf[op] = ring.number
        return op
    }

    /** The ring that now holds the points [ring] had. */
    fun real(ring: Ring?): Ring? {
        var real = ring
        while (real != null && real.points == NONE) real = real.owner
        return real
    }

    fun ringAt(op: Int): Ring = checkNotNull(real(rings[ringOf[op]]))

    fun setOwner(ring: Ring, newOwner: Ring) {
        val owner = real(newOwner.owner)
        if (owner !== newOwner.owner) {
            newOwner.owner = owner
            newOwner.isSweepRing = false
        }
        if (isOwnedBy(newOwner, ring)) {
            newOwner.owner = ring.owner
            newOwner.isSweepRing = false
        }
        ring.owner = newOwner
    }

    private fun isOwnedBy(ring: Ring, owner: Ring): Boolean {
        var r: Ring? = ring
        while (r != null && r !== owner) r = r.owner
        return r != null
    }

    fun setRing(ring: Ring) = forEachPoint(ring.points) { ringOf[it] = ring.number }

    private inline fun forEachPoint(start: Int, action: (Int) -> Unit) {
        var op = start
        do {
            action(op)
            op = next[op]
        } while (op != start)
    }

    private fun unlink(op: Int): Int {
        next[previous[op]] = next[op]
        previous[next[op]] = previous[op]
        return next[op]
    }

    private fun isTriangle(op: Int) = next[next[op]] == previous[op]

    private fun areReallyClose(a: Point, b: Point) = abs(a.x.toLong() - b.x) < 2 && abs(a.y.toLong() - b.y) < 2

    private fun isVerySmallTriangle(op: Int): Boolean {
        if (!isTriangle(op)) return false
        val a = point(previous[op])
        val b = point(op)
        val c = point(next[op])
        return areReallyClose(a, c) || areReallyClose(b, c) || areReallyClose(b, a)
    }

    private fun isProper(op: Int) = op != NONE && next[op] != op && next[op] != previous[op]

    /** Twice the area. */
    private fun doubledArea(start: Int): Double {
        var sum = 0.0
        forEachPoint(start) {
            val a = point(previous[it])
            val b = point(it)
            sum += (a.y.toDouble() + b.y) * (a.x.toDouble() - b.x)
        }
        return sum
    }

    // Cleaning.

    /** Drops spikes, and points in line unless they are kept, and takes apart loops that rounding left. */
    fun clean(dirty: Ring) {
        val ring = real(dirty) ?: return
        val isJudged = ring.isPending
        if (!isProper(ring.points) || (ring.isPending && !isTwistReal(ring))) {
            ring.giveUp()
            return
        }
        ring.isPending = false
        var start = ring.points
        var op = start
        while (true) {
            if (isNeedless(op)) {
                if (op == ring.points) ring.points = previous[op]
                op = unlink(op)
                if (next[op] == op || next[op] == previous[op]) {
                    ring.giveUp()
                    return
                }
                start = op
                continue
            }
            op = next[op]
            if (op == start) break
        }
        splitSelfCrossings(ring)
        if (!isJudged && ring.points != NONE && isVerySmallTriangle(ring.points)) judgeSmallTriangle(ring)
    }

    private fun isNeedless(op: Int): Boolean {
        val a = point(previous[op])
        val b = point(op)
        val c = point(next[op])
        if (orientation(a, b, c) != 0) return false
        if (b == a || b == c || !keepInLine) return true
        val back = (b.x.toDouble() - a.x) * (c.x.toDouble() - b.x) + (b.y.toDouble() - a.y) * (c.y.toDouble() - b.y)
        return back < 0
    }

    /** A very small triangle stays only where the input shows that it is a region. It may have to wait for a twist around it. */
    private fun judgeSmallTriangle(ring: Ring) {
        val around = Waiting()
        if (isTwistReal(ring, around)) return
        val twist = around.ring
        if (twist != null) {
            val later = addRing()
            later.owner = twist
            later.isPending = true
            later.points = ring.points
            setRing(later)
        }
        ring.giveUp()
    }

    private fun splitSelfCrossings(ring: Ring) {
        var op = ring.points
        if (isTriangle(op)) return
        while (true) {
            if (properlyCross(point(previous[op]), point(op), point(next[op]), point(next[next[op]]))) {
                if (op == ring.points || next[op] == ring.points) ring.points = previous[ring.points]
                split(ring, op)
                if (ring.points == NONE) return
                op = ring.points
                if (isTriangle(op)) return
                continue
            }
            op = next[op]
            if (op == ring.points) return
        }
    }

    /** Splits off the loop between two crossing edges: the one before [op] and the one after the point after it. */
    private fun split(ring: Ring, op: Int) {
        val before = previous[op]
        val second = next[op]
        val after = next[second]
        ring.points = before
        val at = crossingPoint(point(before), point(op), point(second), point(after)) ?: Point.ZERO
        val crossingMark = marks?.at(mark[before], mark[op], mark[second], mark[after]) ?: 0
        val area = doubledArea(before)
        if (abs(area) < 4) {
            ring.giveUp()
            return
        }
        val loopArea = doubledTriangleArea(at, point(op), point(second))
        ring.isSweepRing = false
        if (at == point(before) || at == point(after)) {
            previous[after] = before
            next[before] = after
        } else {
            val middle = addPoint(at, crossingMark, ring)
            previous[middle] = before
            next[middle] = after
            previous[after] = middle
            next[before] = middle
        }
        // A smaller loop that goes the other way is a twist: a hole or an island that rounding may have made up.
        val isTwist = abs(loopArea) <= abs(area / 2) && (loopArea > 0) != (area > 0)
        if (abs(loopArea) < 1) return
        val loop = addRing()
        loop.owner = if (isTwist) ring else ring.owner
        loop.isTwist = isTwist
        loop.isPending = isTwist
        ringOf[op] = loop.number
        ringOf[second] = loop.number
        val tip = addPoint(at, crossingMark, loop)
        previous[tip] = second
        next[tip] = op
        loop.points = tip
        previous[op] = tip
        next[second] = tip
        if (!isTree || isTwist) return
        val (outer, inner) = if (contains(tip, before)) loop to ring else ring to loop
        outer.splits = (outer.splits ?: mutableListOf()).also { it.add(inner) }
    }

    private fun doubledTriangleArea(a: Point, b: Point, c: Point): Double =
        (c.y.toDouble() + a.y) * (c.x.toDouble() - a.x) + (a.y.toDouble() + b.y) * (a.x.toDouble() - b.x) +
            (b.y.toDouble() + c.y) * (b.x.toDouble() - c.x)

    // Judging twists.

    private class Waiting(var ring: Ring? = null)

    /**
     * Whether a loop past a place where rounding crossed the two sides of a narrow neck is a real region. It is one where,
     * at a point inside the loop and the rest of the ring, the input's answer is the one the loop claims, and no point of
     * the loop farther than [NEAR] from the input can differ from that one. The answer changes only across edges, so each
     * edge that enters the loop may cut off only a piece near one edge of the input. No other ring may enter the loop.
     */
    private fun isTwistReal(twist: Ring, waiting: Waiting? = null): Boolean {
        val rest = if (twist.isTwist) twist.owner else null
        val tip = point(twist.points)
        val corners = arrayOf(tip, point(next[twist.points]), point(next[next[twist.points]]))
        if (isVerySmallTriangle(twist.points) && !hasRoom(corners)) return false
        val loop = TwistLoop(corners)
        val near = mutableListOf<Segment>()
        val inputWinding = IntArray(2)
        for (m in input.minima.indices) {
            val kind = if (input.minimaAreClip[m]) 1 else 0
            var v = input.minima[m]
            do {
                val a = Point(input.at[v])
                val b = Point(input.at[input.next[v]])
                if (!(loop.isDeep(a) && loop.isDeep(b))) {
                    val turn = loop.windingOf(a, b)
                    if (turn == ON_EDGE) return false
                    inputWinding[kind] += turn
                    if (loop.isNearBox(a, b)) {
                        if (loop.isEnteredBy(a, b) && !loop.cutsOffNear(a, b, a, b)) return false
                        near.add(Segment(a, b))
                    }
                }
                v = input.next[v]
            } while (!input.isLowest(v))
        }
        var restWinding = 0
        var otherWinding = 0
        for (ring in rings) {
            if (ring === twist || !isProper(ring.points) || isVerySmallTriangle(ring.points)) continue
            var winding = 0
            forEachPoint(ring.points) {
                val a = point(it)
                val b = point(next[it])
                if (ring !== rest && !isTree && loop.isDeep(a) && loop.isDeep(b)) return@forEachPoint
                val turn = loop.windingOf(a, b)
                if (turn == ON_EDGE) return false
                winding += turn
                if (loop.isEnteredBy(a, b) && (ring !== rest || near.none { s -> loop.cutsOffNear(a, b, s.a, s.b) })) return false
            }
            when {
                ring === rest -> restWinding += winding
                !ring.isPending -> otherWinding += winding
                winding != 0 -> if (waiting == null) return false else waiting.ring = ring
            }
        }
        if (waiting?.ring != null) return false
        return isClaimRight(loop.winding, rest, restWinding, otherWinding, inputWinding)
    }

    private fun isClaimRight(loopWinding: Int, rest: Ring?, restWinding: Int, otherWinding: Int, inputWinding: IntArray): Boolean {
        val around = if (rest == null) -loopWinding else restWinding
        // Alone, a small triangle is an island where nothing else is filled, or a hole in one outer ring.
        val isAlone = if (rest == null) around < 0 else around > 0
        if (loopWinding == 0 || around != -loopWinding || otherWinding != (if (isAlone) 0 else 1)) return false
        if (rest != null && isTree && rest.node?.isHole != (around < 0)) return false
        val inSubject = isFilled(inputWinding[0])
        val inClip = isFilled(inputWinding[1])
        val isInside = when (type) {
            ClipType.INTERSECTION -> inSubject && inClip
            ClipType.UNION -> inSubject || inClip
            ClipType.DIFFERENCE -> inSubject && !inClip
            ClipType.XOR -> inSubject != inClip
        }
        return isInside == (around < 0)
    }

    private fun isFilled(winding: Int) = when (fill) {
        FillRule.EVEN_ODD -> winding and 1 != 0
        FillRule.NON_ZERO -> winding != 0
        FillRule.POSITIVE -> winding > 0
    }

    /** Whether a small triangle has room for a point [NEAR] from each side. */
    private fun hasRoom(corners: Array<Point>): Boolean {
        val k = when {
            areReallyClose(corners[0], corners[1]) -> 0
            areReallyClose(corners[1], corners[2]) -> 1
            else -> 2
        }
        val a = corners[k]
        val b = corners[(k + 1) % 3]
        val c = corners[(k + 2) % 3]
        val area = (b.x.toLong() - a.x) * (c.y.toLong() - a.y) - (b.y.toLong() - a.y) * (c.x.toLong() - a.x)
        val around = a.toReal().distanceTo(b.toReal()) + b.toReal().distanceTo(c.toReal()) + c.toReal().distanceTo(a.toReal())
        return abs(area).toDouble() >= NEAR * around
    }

    // Finding what is inside what.

    fun isHeld(ring: Ring): Boolean {
        if (ring.points == NONE) return false
        if (ring.isBuilt) return true
        clean(ring)
        if (ring.points == NONE) return false
        val path = pathOf(ring.points) ?: return false
        ring.path = path
        ring.box = path.points.box
        return true
    }

    fun pathOf(start: Int): MarkedPath? {
        if (!isProper(start)) return null
        val points = PointList()
        val pathMarks = if (marks == null) null else IntList()
        val first = next[start]
        var op = first
        do {
            val p = point(op)
            if (points.isEmpty() || p != points.last()) {
                points.add(p)
                pathMarks?.add(mark[op])
            }
            op = next[op]
        } while (op != first)
        return MarkedPath(points, pathMarks)
    }

    /** The ring's points, cleaned as far as it takes to see which side of another ring they are on. */
    private fun cleanedPoints(start: Int): PointList {
        fun inLine(before: Point, p: Point, after: Point) = (p.x == after.x && p.x == before.x) || (p.y == after.y && p.y == before.y)
        var op = start
        while (next[op] != start && inLine(point(previous[op]), point(op), point(next[op]))) op = next[op]
        val points = PointList()
        points.add(point(op))
        op = next[op]
        while (op != start) {
            if (!inLine(points.last(), point(op), point(next[op]))) points.add(point(op))
            op = next[op]
        }
        return points
    }

    private fun pointsOf(start: Int) = PointList().also { list -> forEachPoint(start) { list.add(point(it)) } }

    /** Whether the ring at [outer] holds the ring at [inner], as far as its points tell; two of them have to agree. */
    fun contains(outer: Int, inner: Int): Boolean {
        val points = pointsOf(outer)
        return containsBy(inner) { points.sideOf(it) } ?: containsCleaned(outer, inner)
    }

    private fun containsCleaned(outer: Int, inner: Int): Boolean {
        val points = cleanedPoints(outer)
        val innerPoints = cleanedPoints(inner)
        var side = Side.ON
        innerPoints.forEach { p ->
            val here = points.sideOf(p)
            if (here != Side.ON) {
                if (here == side) return here == Side.INSIDE
                side = here
            }
        }
        val box = innerPoints.box
        val middle = Point(((box.left.toLong() + box.right) / 2).toInt(), ((box.top.toLong() + box.bottom) / 2).toInt())
        return side == Side.INSIDE && points.sideOf(middle) == Side.INSIDE
    }

    private inline fun containsBy(inner: Int, locate: (Point) -> Side): Boolean? {
        var side = Side.ON
        forEachPoint(inner) {
            val here = locate(point(it))
            if (here != Side.ON) {
                if (here == side) return here == Side.INSIDE
                side = here
            }
        }
        return null
    }

    private fun contains(outer: Ring, inner: Ring): Boolean {
        val points = checkNotNull(outer.path).points
        val index = (if (points.size > LEAST_TO_INDEX) outer.index() else null) ?: return contains(outer.points, inner.points)
        return containsBy(inner.points) { index.locate(it) } ?: containsCleaned(outer.points, inner.points)
    }

    private fun moveIntoSplit(ring: Ring, splits: MutableList<Ring>, skipped: Ring?): Boolean {
        // The list can grow while it is gone through.
        var i = 0
        while (i < splits.size) {
            var split = splits[i++]
            val inner = split.splits
            if (split.points == NONE && inner != null) {
                if (split.checkedFor === ring) continue
                split.checkedFor = ring
                if (moveIntoSplit(ring, inner, skipped)) return true
            }
            val wasGivenUp = split.isGivenUp
            split = real(split) ?: continue
            if (split === ring || (wasGivenUp && split === skipped) || split.checkedFor === ring) continue
            split.checkedFor = ring
            split.splits?.let { if (moveIntoSplit(ring, it, skipped)) return true }
            if (!isHeld(split) || ring.box !in split.box || !contains(split, ring)) continue
            if (isOwnedBy(split, ring)) {
                split.owner = ring.owner
                split.isSweepRing = false
            }
            ring.owner = split
            return true
        }
        return false
    }

    /** Whether a point of [inner] is on [side] of [outer], and so clearly that rounding cannot have moved it there. */
    private fun hasPointClearly(inner: Int, outer: Int, side: Side): Boolean {
        val points = pointsOf(outer)
        forEachPoint(inner) {
            val p = point(it)
            if (points.sideOf(p) == side && CLEAR_OFFSETS.all { offset -> points.sideOf(p + offset) == side }) return true
        }
        return false
    }

    private fun isBesideOwner(owner: Ring, ring: Ring) =
        (owner.isSweepRing && owner.isSweepOuter == ring.isSweepOuter && (owner.node == null || owner.isPlacedBySweep)) || owner.isJoined

    /** Where the ring closes, the sweep knows what is around it even where points cannot tell. */
    private fun checkSweepOwner(ring: Ring, sweepOwner: Ring, roots: MutableList<RingNode>) {
        if (!sweepOwner.isSweepRing) return
        val isAtRoot = sweepOwner.node == null && sweepOwner.owner == null && isHeld(sweepOwner)
        if (!isAtRoot && (sweepOwner.node == null || !sweepOwner.isPlacedBySweep)) return
        val isInside = sweepOwner.isSweepOuter != ring.isSweepOuter
        val expected = if (isInside) sweepOwner else sweepOwner.owner
        if (ring.owner !== expected) {
            if (!isInside && ring.owner !== sweepOwner) return
            if (hasPointClearly(ring.points, sweepOwner.points, if (isInside) Side.OUTSIDE else Side.INSIDE)) return
            ring.owner = expected
            if (expected != null && expected.node == null) place(expected, roots)
        }
        ring.isPlacedBySweep = true
    }

    /** Puts a ring into the tree under the ring that holds it. */
    fun place(ring: Ring, roots: MutableList<RingNode>) {
        if (ring.node != null || !ring.isBuilt) return
        var sweepOwner = if (ring.isSweepRing) ring.owner else null
        while (sweepOwner != null && sweepOwner.isJoined) sweepOwner = sweepOwner.owner
        var isAsSwept = ring.isSweepRing
        var holder: Ring? = null
        // Once the ring is in an owner's box but not inside it they may overlap by under a unit.
        var skipGivenUp = true
        while (!ring.isTwist) {
            val owner = ring.owner ?: break
            val splits = owner.splits
            if (splits != null && moveIntoSplit(ring, splits, if (skipGivenUp) real(owner.owner) else null)) break
            if (owner.points != NONE && isHeld(owner) && ring.box in owner.box) {
                if (contains(owner, ring)) {
                    holder = owner
                    break
                }
                skipGivenUp = false
            }
            isAsSwept = isAsSwept && isBesideOwner(owner, ring)
            ring.owner = owner.owner
        }
        ring.owner?.let { if (it.node == null) place(it, roots) }
        ring.isPlacedBySweep = isAsSwept && (
            ring.owner == null || (
                holder != null && ring.owner === holder && holder.isSweepRing && holder.isSweepOuter != ring.isSweepOuter &&
                    holder.isPlacedBySweep
                )
            )
        if (isAsSwept && holder != null && holder.isSweepRing && holder.isSweepOuter == ring.isSweepOuter) sweepOwner = holder
        if (sweepOwner != null) checkSweepOwner(ring, sweepOwner, roots)
        val parent = ring.owner?.node
        val node = RingNode(checkNotNull(ring.path), isHole = parent != null && !parent.isHole)
        ring.node = node
        if (parent != null) parent.children.add(node) else roots.add(node)
    }

    private companion object {
        const val FIRST_ROOM = 64

        /** With fewer points a ring is as fast to look through as its index is to make. */
        const val LEAST_TO_INDEX = 64
        val CLEAR_OFFSETS = arrayOf(Point(-2, -2), Point(2, -2), Point(-2, 2), Point(2, 2))
    }
}

/** A point nearer than this to an edge of the input may be on either side of the rounded result's boundary. */
private const val NEAR = 0.7
private const val ON_EDGE = Int.MIN_VALUE

/** The three corners of a loop and a point inside it, whose coordinates are doubled so that they can be halves. */
private class TwistLoop(private val corners: Array<Point>) {
    private val turn = orientation(corners[0], corners[1], corners[2])
    private val insideX = doubledMean(corners[0].x, corners[1].x, corners[2].x)
    private val insideY = doubledMean(corners[0].y, corners[1].y, corners[2].y)
    private val left = minOf(corners[0].x, corners[1].x, corners[2].x) - 1L
    private val right = maxOf(corners[0].x, corners[1].x, corners[2].x) + 1L
    private val top = minOf(corners[0].y, corners[1].y, corners[2].y) - 1L
    private val bottom = maxOf(corners[0].y, corners[1].y, corners[2].y) + 1L

    /** How the loop winds about the point inside it: 0 where that point is on its edge. */
    val winding: Int

    init {
        var sum = 0
        for (i in corners.indices) {
            val part = windingOf(corners[i], corners[(i + 1) % 3])
            sum = if (part == ON_EDGE || sum == ON_EDGE) ON_EDGE else sum + part
        }
        winding = if (sum == ON_EDGE) 0 else sum
    }

    private fun doubledMean(a: Int, b: Int, c: Int): Long =
        2L * a + (2.0 * ((b.toLong() - a + c.toLong() - a).toDouble()) / 3).roundedToLong()

    /** What the edge adds to the winding about the point inside, or [ON_EDGE] where that point is on it. */
    fun windingOf(a: Point, b: Point): Int {
        val ax = 2L * a.x
        val ay = 2L * a.y
        val bx = 2L * b.x
        val by = 2L * b.y
        if ((ay <= insideY) == (by <= insideY)) {
            val isOn = ay == insideY && (ax == insideX || (by == insideY && (ax < insideX) != (bx < insideX)))
            return if (isOn) ON_EDGE else 0
        }
        val side = sideOfInside(a, b)
        if (side == 0) return ON_EDGE
        return if ((by > ay) == (side > 0)) side else 0
    }

    private fun sideOfInside(a: Point, b: Point): Int {
        val dx = 2 * (b.x.toLong() - a.x)
        val dy = 2 * (b.y.toLong() - a.y)
        return (Int128.ofProduct(dx, insideY - 2L * b.y) - Int128.ofProduct(dy, insideX - 2L * b.x)).sign
    }

    private fun isInside(p: Point) = (0..2).all { orientation(corners[it], corners[(it + 1) % 3], p) == turn }

    /** Whether a point is inside the loop and [NEAR] or more from its sides. */
    fun isDeep(p: Point): Boolean {
        if (p.x <= left || p.x >= right || p.y <= top || p.y >= bottom || !isInside(p)) return false
        return (0..2).all { squaredLineDistance(p, corners[it], corners[(it + 1) % 3]) >= NEAR * NEAR }
    }

    fun isNearBox(a: Point, b: Point): Boolean =
        maxOf(a.x, b.x) >= left && minOf(a.x, b.x) <= right && maxOf(a.y, b.y) >= top && minOf(a.y, b.y) <= bottom

    /** Whether the segment goes through the inside of the loop or along part of a side. */
    fun isEnteredBy(a: Point, b: Point): Boolean {
        if (a == b || !isNearBox(a, b)) return false
        var isAlongSide = false
        var below = 0
        var above = 0
        for (i in 0..2) {
            val sideA = orientation(corners[i], corners[(i + 1) % 3], a)
            val sideB = orientation(corners[i], corners[(i + 1) % 3], b)
            if (sideA == 0 && sideB == 0) {
                isAlongSide = true
            } else if (sideA != turn && sideB != turn) {
                return false
            }
            val side = orientation(a, b, corners[i])
            if (side < 0) below++
            if (side > 0) above++
        }
        return isAlongSide || (below > 0 && above > 0)
    }

    /** Whether the part of the loop that a-b cuts off, as seen from the point inside, is all near the edge from [s] to [t]. */
    fun cutsOffNear(a: Point, b: Point, s: Point, t: Point): Boolean {
        if (isInside(a) || isInside(b) || !isNear(a, s, t) || !isNear(b, s, t)) return false
        val side = sideOfInside(a, b)
        return corners.all { orientation(a, b, it) * side > 0 || isNear(it, s, t) }
    }

    private fun isNear(p: Point, s: Point, t: Point): Boolean {
        val dx = t.x.toDouble() - s.x
        val dy = t.y.toDouble() - s.y
        val px = p.x.toDouble() - s.x
        val py = p.y.toDouble() - s.y
        val along = if (dx == 0.0 && dy == 0.0) 0.0 else ((px * dx + py * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
        val offX = px - along * dx
        val offY = py - along * dy
        return offX * offX + offY * offY < NEAR * NEAR
    }
}

/** The squared distance from [p] to the endless line through [a] and [b]. */
internal fun squaredLineDistance(p: Point, a: Point, b: Point): Double {
    val c = b.x.toDouble() - a.x
    val d = b.y.toDouble() - a.y
    if (c == 0.0 && d == 0.0) return 0.0
    val cross = (p.x.toDouble() - a.x) * d - c * (p.y.toDouble() - a.y)
    return cross * cross / (c * c + d * d)
}

/** Whether two segments cross inside both. */
internal fun properlyCross(a: Point, b: Point, c: Point, d: Point): Boolean {
    val dy1 = b.y.toDouble() - a.y
    val dx1 = b.x.toDouble() - a.x
    val dy2 = d.y.toDouble() - c.y
    val dx2 = d.x.toDouble() - c.x
    val cross = dy1 * dx2 - dy2 * dx1
    if (cross == 0.0) return false
    fun isWithin(t: Double) = if (cross > 0) t > 0 && t < cross else t < 0 && t > cross
    val acX = a.x.toDouble() - c.x
    val acY = a.y.toDouble() - c.y
    return isWithin(acX * dy2 - acY * dx2) && isWithin(acX * dy1 - acY * dx1)
}

/**
 * Where the lines of two segments cross, held to the first segment, or null for parallel ones. An end of a segment that is
 * half a unit from the other's line is taken in place of a rounded crossing right beside it.
 */
internal fun crossingPoint(a1: Point, b1: Point, a2: Point, b2: Point): Point? {
    // Both are worked out from their lower end, so that a shared edge rounds the same whichever way it goes.
    fun isTurned(a: Point, b: Point) = b.y > a.y || (b.y == a.y && b.x < a.x)
    val a = if (isTurned(a1, b1)) b1 else a1
    val b = if (isTurned(a1, b1)) a1 else b1
    val c = if (isTurned(a2, b2)) b2 else a2
    val d = if (isTurned(a2, b2)) a2 else b2
    val dx1 = b.x.toDouble() - a.x
    val dy1 = b.y.toDouble() - a.y
    val dx2 = d.x.toDouble() - c.x
    val dy2 = d.y.toDouble() - c.y
    val determinant = dy1 * dx2 - dy2 * dx1
    if (determinant == 0.0) return null
    val t = ((a.x.toDouble() - c.x) * dy2 - (a.y.toDouble() - c.y) * dx2) / determinant
    if (t <= 0.0) return a
    if (t >= 1.0) return b
    val x = kotlin.math.round(a.x + t * dx1).rounded()
    val y = kotlin.math.round(a.y + t * dy1).rounded()
    val length1 = sqrt(dx1 * dx1 + dy1 * dy1)
    val length2 = sqrt(dx2 * dx2 + dy2 * dy2)
    if (length1 < LEAST_TO_SNAP || length2 < LEAST_TO_SNAP) return Point(x, y)
    var nearest = Point(x, y)
    var nearestDistance = 3L
    fun offer(end: Point, from: Point, dx: Double, dy: Double, length: Double) {
        val offX = abs(end.x.toLong() - x)
        val offY = abs(end.y.toLong() - y)
        if (offX > 1 || offY > 1 || offX + offY >= nearestDistance) return
        if (abs(dx * (end.y.toDouble() - from.y) - dy * (end.x.toDouble() - from.x)) > length / 2) return
        nearest = end
        nearestDistance = offX + offY
    }
    offer(a, c, dx2, dy2, length2)
    offer(b, c, dx2, dy2, length2)
    offer(c, a, dx1, dy1, length1)
    offer(d, a, dx1, dy1, length1)
    return nearest
}

private const val LEAST_TO_SNAP = 8.0
