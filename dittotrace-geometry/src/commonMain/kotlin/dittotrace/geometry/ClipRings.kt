package dittotrace.geometry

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

    /** Makes room for [added] points at once, where it is known how many will come. */
    fun ensureRoom(added: Int) {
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
        val at = at
        val mark = mark
        val next = next
        val previous = previous
        val flags = flags
        val items = points.items
        val first = count
        var last = first - 1
        for (i in 0 until points.size) {
            val p = items[i]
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
        val next = next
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
    val input: ClipInput,
    val type: ClipType,
    val fill: FillRule,
    val keepInLine: Boolean,
    val isTree: Boolean,
    val marks: CrossingMarks?,
) {
    private var count = 0

    // Most results have about as many points as the input, so the arrays seldom have to grow.
    private val room = maxOf(FIRST_ROOM, input.count)
    var at = LongArray(room)
        private set
    var mark = IntArray(room)
        private set
    var next = IntArray(room)
        private set
    var previous = IntArray(room)
        private set
    var ringOf = IntArray(room)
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

    internal fun isOwnedBy(ring: Ring, owner: Ring): Boolean {
        var r: Ring? = ring
        while (r != null && r !== owner) r = r.owner
        return r != null
    }

    fun setRing(ring: Ring) = forEachPoint(ring.points) { ringOf[it] = ring.number }

    internal inline fun forEachPoint(start: Int, action: (Int) -> Unit) {
        var op = start
        do {
            action(op)
            op = next[op]
        } while (op != start)
    }

    internal fun isProper(op: Int) = op != NONE && next[op] != op && next[op] != previous[op]

    // Cleaning.

    // Judging twists.

    // Finding what is inside what.

    internal companion object {
        const val FIRST_ROOM = 64
        const val LEAST_DOUBLED_AREA = 4

        /** With fewer points a ring is as fast to look through as its index is to make. */
        const val LEAST_TO_INDEX = 64
        val CLEAR_OFFSETS = arrayOf(Point(-2, -2), Point(2, -2), Point(-2, 2), Point(2, 2))
    }
}
