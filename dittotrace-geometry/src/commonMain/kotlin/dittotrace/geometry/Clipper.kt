package dittotrace.geometry

import dittotrace.maths.nearestEven
import kotlin.math.abs
import kotlin.math.floor

/**
 * Clips polygons with polygons: a level line sweeps up over all edges at once, from the largest y to the smallest, and
 * keeps the edges that cross it in order from left to right. Results do not depend on the order the paths are given in
 * but for the choice among equal ones.
 *
 * The edges, points and vertices are rows of arrays and not objects, so that a clip leaves almost nothing to collect.
 */
internal class Clipper(private val marks: CrossingMarks? = null) {
    private val input = ClipInput()

    /** Whether points in line with their neighbours stay in the result. */
    var keepInLine = true

    fun addSubject(points: PointList, pointMarks: IntList? = null) = input.add(points, pointMarks, isClip = false)

    fun addClip(points: PointList, pointMarks: IntList? = null) = input.add(points, pointMarks, isClip = true)

    /** The rings of the result one after the other. Outer rings have an area above zero and holes one below it. */
    fun paths(type: ClipType, fill: FillRule): List<MarkedPath> {
        val rings = sweep(type, fill, isTree = false) ?: return emptyList()
        val paths = mutableListOf<MarkedPath>()
        // Cleaning a ring can add rings to the end.
        var i = 0
        while (i < rings.rings.size) {
            val ring = rings.rings[i++]
            if (ring.points == NONE) continue
            rings.clean(ring)
            rings.pathOf(ring.points)?.let { paths.add(it) }
        }
        return paths
    }

    /** The outer rings of the result, each with its holes, those with the islands in them, and so on. */
    fun tree(type: ClipType, fill: FillRule): List<RingNode> {
        val rings = sweep(type, fill, isTree = true) ?: return emptyList()
        val roots = mutableListOf<RingNode>()
        var i = 0
        while (i < rings.rings.size) {
            val ring = rings.rings[i++]
            if (rings.isHeld(ring)) rings.place(ring, roots)
        }
        return roots
    }

    /** Null where rounding led the sweep into a state it cannot go on from. */
    private fun sweep(type: ClipType, fill: FillRule, isTree: Boolean): ClipRings? {
        val rings = ClipRings(input, type, fill, keepInLine, isTree, marks)
        return if (ClipSweep(input, rings, type, fill, keepInLine, isTree, marks).run()) rings else null
    }
}

/** The sweep itself. Edges are numbers, and [NONE] is no edge. */
private class ClipSweep(
    private val input: ClipInput,
    private val out: ClipRings,
    private val type: ClipType,
    private val fill: FillRule,
    private val keepInLine: Boolean,
    private val isTree: Boolean,
    private val marks: CrossingMarks?,
) {
    // The table of edges. A bound is a run of edges going up from a lowest point; one row follows it from edge to edge.
    private var rows = 0
    private var freed = NONE
    private var next = IntArray(FIRST_ROOM)
    private var previous = IntArray(FIRST_ROOM)
    private var x = IntArray(FIRST_ROOM)
    private var slope = DoubleArray(FIRST_ROOM)
    private var bottom = LongArray(FIRST_ROOM)
    private var top = LongArray(FIRST_ROOM)
    private var bottomMark = IntArray(FIRST_ROOM)
    private var topMark = IntArray(FIRST_ROOM)

    /** The level that [x] was last set for. */
    private var levelOfX = IntArray(FIRST_ROOM)

    /** For each column of the plane the edge that was last put in there, which can have moved or gone since. */
    private lateinit var columns: IntArray
    private var columnWidth = 1L
    private var leftmost = 0

    /** Which check of an edge against the one before it is the one that counts. */
    private var check = IntArray(FIRST_ROOM)
    private var isTouched = BooleanArray(FIRST_ROOM)

    /** 1 where the path goes the way of the sweep and -1 where it goes against it. */
    private var direction = IntArray(FIRST_ROOM)
    private var winding = IntArray(FIRST_ROOM)
    private var otherWinding = IntArray(FIRST_ROOM)
    private var isLeftBound = BooleanArray(FIRST_ROOM)
    private var isClip = BooleanArray(FIRST_ROOM)

    /** [LEFT] or [RIGHT] for an edge that runs along the one beside it, so that neither is a boundary, or 0. */
    private var joinedTo = ByteArray(FIRST_ROOM)
    private var nextLevel = IntArray(FIRST_ROOM)
    private var ring = arrayOfNulls<Ring>(FIRST_ROOM)
    private var topVertex = IntArray(FIRST_ROOM)
    private var lowest = IntArray(FIRST_ROOM)

    private var firstEdge = NONE
    private var firstLevel = NONE
    private var bandBottom = 0

    /** Where the sweep is: the level that [xNow] is asked for. */
    private var level = 0

    /** The levels where edges end, and the edges that end at the current one. */
    private val levels = SweepQueue()
    private val ending = IntList()
    private var endingKeys = LongArray(0)

    /** The levels where an edge can come to lie before the one that is before it, and the edges that need to be looked at again. */
    private val checks = SweepQueue()
    private var checkCount = 0
    private val touched = IntList()
    private lateinit var minima: IntArray
    private var nextMinimum = 0

    private val levelRuns = IntList()
    private val joinFirsts = IntList()
    private val joinSeconds = IntList()

    private var crossingLeft = IntArray(FIRST_ROOM)
    private var crossingRight = IntArray(FIRST_ROOM)
    private var crossingKey = LongArray(FIRST_ROOM)
    private var crossingAt = LongArray(FIRST_ROOM)
    private var crossings = 0

    private var order = IntArray(FIRST_ROOM)

    // Stretches of the edges that are out of order: from and to are places in the order.
    private val stretchFrom = IntList()
    private val stretchTo = IntList()
    private val stretchLargest = IntList()
    private val stretchFirst = IntList()

    /** Points made at a crossing that have no mark of their own yet. */
    private val unmarked = IntList()
    private var isCollecting = false

    /** Two edges on the same side of their rings met, which only rounding can cause. */
    private var hasFailed = false

    fun run(): Boolean {
        sortMinima()
        if (minima.isEmpty()) return true
        setColumns()
        var y = popLevel()
        level = y
        while (!hasFailed) {
            addBounds(y)
            doLevels()
            if (levelRuns.size > 1) joinLevelRuns()
            levelRuns.clear()
            bandBottom = y
            if (nextMinimum == minima.size && levels.isEmpty()) break
            y = popLevel()
            doCrossings(y)
            doTops()
            doLevels()
        }
        if (!hasFailed) joinRings()
        return !hasFailed
    }

    // Points and edges.

    private fun bottomOf(e: Int) = Point(bottom[e])
    private fun topOf(e: Int) = Point(top[e])
    private fun vertexAt(v: Int) = Point(input.at[v])

    private fun isLevel(e: Int) = topOf(e).y == bottomOf(e).y
    private fun isHot(e: Int) = ring[e] != null
    private fun isFront(e: Int) = checkNotNull(ring[e]).frontEdge == e
    private fun isHighest(e: Int) = input.isHighest(topVertex[e])

    private fun nextVertex(e: Int) = if (direction[e] > 0) input.next[topVertex[e]] else input.previous[topVertex[e]]

    /** The top of the edge beside the lowest point that [e] starts from. */
    private fun topOfPartner(e: Int): Point {
        val v = topVertex[e]
        return vertexAt(if (direction[e] > 0) input.previous[input.previous[v]] else input.next[input.next[v]])
    }

    private fun setSlope(e: Int) {
        val from = bottomOf(e)
        val to = topOf(e)
        val dy = to.y.toDouble() - from.y
        slope[e] = when {
            dy != 0.0 -> (to.x.toDouble() - from.x) / dy
            to.x > from.x -> -Double.MAX_VALUE
            else -> Double.MAX_VALUE
        }
    }

    private fun xAt(e: Int, y: Int): Long {
        val from = bottomOf(e)
        val to = topOf(e)
        return when {
            y == to.y || to.x == from.x -> to.x.toLong()
            y == from.y -> from.x.toLong()
            else -> from.x + (slope[e] * (y.toDouble() - from.y)).nearestEven()
        }
    }

    /** Where [e] is at the level of the sweep. Most edges are not asked at most levels. */
    private fun xNow(e: Int): Int {
        if (levelOfX[e] != level) setX(e, xAt(e, level).toInt())
        return x[e]
    }

    private fun setX(e: Int, to: Int) {
        x[e] = to
        levelOfX[e] = level
    }

    private fun addEdge(vertex: Int, goes: Int, minimum: Int): Int {
        var e = freed
        if (e != NONE) {
            freed = nextLevel[e]
        } else {
            if (rows == next.size) growEdges()
            e = rows++
        }
        next[e] = NONE
        previous[e] = NONE
        nextLevel[e] = NONE
        winding[e] = 0
        otherWinding[e] = 0
        joinedTo[e] = 0
        ring[e] = null
        direction[e] = goes
        bottom[e] = input.at[vertex]
        bottomMark[e] = input.mark[vertex]
        setX(e, bottomOf(e).x)
        topVertex[e] = if (goes > 0) input.next[vertex] else input.previous[vertex]
        top[e] = input.at[topVertex[e]]
        topMark[e] = input.mark[topVertex[e]]
        lowest[e] = vertex
        isClip[e] = input.minimaAreClip[minimum]
        setSlope(e)
        return e
    }

    private fun growEdges() {
        val size = rows * 2
        next = next.copyOf(size)
        previous = previous.copyOf(size)
        x = x.copyOf(size)
        slope = slope.copyOf(size)
        bottom = bottom.copyOf(size)
        top = top.copyOf(size)
        bottomMark = bottomMark.copyOf(size)
        topMark = topMark.copyOf(size)
        levelOfX = levelOfX.copyOf(size)
        check = check.copyOf(size)
        isTouched = isTouched.copyOf(size)
        direction = direction.copyOf(size)
        winding = winding.copyOf(size)
        otherWinding = otherWinding.copyOf(size)
        isLeftBound = isLeftBound.copyOf(size)
        isClip = isClip.copyOf(size)
        joinedTo = joinedTo.copyOf(size)
        nextLevel = nextLevel.copyOf(size)
        ring = ring.copyOf(size)
        topVertex = topVertex.copyOf(size)
        lowest = lowest.copyOf(size)
    }

    private fun removeEdge(e: Int) {
        val before = previous[e]
        val after = next[e]
        if (before == NONE && after == NONE && e != firstEdge) return
        if (before != NONE) next[before] = after else firstEdge = after
        if (after != NONE) {
            previous[after] = before
            touch(after)
        }
        // Cleared so that a second call still sees that the edge is gone.
        previous[e] = NONE
        next[e] = NONE
        check[e] = ++checkCount
        nextLevel[e] = freed
        freed = e
    }

    /** Swaps two edges, [left] being right before [right]. */
    private fun swap(left: Int, right: Int) {
        val after = next[right]
        if (after != NONE) previous[after] = left
        val before = previous[left]
        if (before != NONE) next[before] = right else firstEdge = right
        previous[right] = before
        next[right] = left
        previous[left] = right
        next[left] = after
        touch(right)
        touch(left)
    }

    /** Notes that [e] or an edge beside it changed, so that their order has to be looked at. */
    private fun touch(e: Int) {
        if (isTouched[e]) return
        isTouched[e] = true
        touched.add(e)
    }

    // The levels at which something happens.

    private fun sortMinima() {
        val keys = LongArray(input.minima.size) { sweepKey(vertexAt(input.minima[it])) }
        minima = IntArray(keys.size) { it }.also { it.sortByKeys(keys) }
    }

    /** Orders points by falling y, then by growing x. */
    private fun sweepKey(p: Point) = (p.y.inv().toLong() shl Int.SIZE_BITS) or (p.x.toLong() - Int.MIN_VALUE)

    private fun minimumY(index: Int) = vertexAt(input.minima[minima[index]]).y

    /** The next level up, with the edges that end there. Lowest points wait in their own list until [addBounds] takes them. */
    private fun popLevel(): Int {
        val y = if (nextMinimum == minima.size) {
            levels.firstLevel()
        } else if (levels.isEmpty()) {
            minimumY(nextMinimum)
        } else {
            maxOf(minimumY(nextMinimum), levels.firstLevel())
        }
        ending.clear()
        while (!levels.isEmpty() && levels.firstLevel() == y) {
            ending.add(levels.firstEdge())
            levels.removeFirst()
        }
        return y
    }

    private fun pushLevelEdge(e: Int) {
        nextLevel[e] = firstLevel
        firstLevel = e
    }

    private fun doLevels() {
        while (firstLevel != NONE) {
            val e = firstLevel
            firstLevel = nextLevel[e]
            doLevelEdge(e)
        }
    }

    // Bounds that start.

    private fun addBounds(y: Int) {
        var finger = NONE
        while (nextMinimum < minima.size && minimumY(nextMinimum) == y) {
            val minimum = minima[nextMinimum++]
            val vertex = input.minima[minimum]
            var left = addEdge(vertex, -1, minimum)
            var right = addEdge(vertex, 1, minimum)
            val isTurned = when {
                isLevel(left) -> slope[left] == -Double.MAX_VALUE
                isLevel(right) -> slope[right] == Double.MAX_VALUE
                else -> slope[left] < slope[right]
            }
            if (isTurned) left = right.also { right = left }
            isLeftBound[left] = true
            insertLeft(left, finger)
            finger = left
            setWinding(left)
            val contributes = contributes(left)
            isLeftBound[right] = false
            winding[right] = winding[left]
            otherWinding[right] = otherWinding[left]
            insertRight(left, right)
            val at = bottomOf(left)
            if (contributes) {
                startRing(left, right, at, bottomMark[left], isNew = true)
                if (!isLevel(left)) joinLeft(left, at, bottomMark[left])
            }
            while (next[right] != NONE && isInOrder(next[right], right)) {
                val other = next[right]
                cross(right, other, bottomOf(right), bottomMark[right])
                swap(right, other)
            }
            if (isLevel(right)) {
                pushLevelEdge(right)
            } else {
                joinRight(right, bottomOf(right), bottomMark[right])
                levels.add(topOf(right).y, right)
            }
            if (isLevel(left)) pushLevelEdge(left) else levels.add(topOf(left).y, left)
        }
    }

    private fun isInOrder(resident: Int, newcomer: Int): Boolean {
        if (xNow(newcomer) != xNow(resident)) return xNow(newcomer) > xNow(resident)
        val at = bottomOf(newcomer)
        val turn = orientation(topOf(resident), at, topOf(newcomer))
        if (turn != 0) return turn < 0
        // They are in line, so what they do next decides.
        if (!isHighest(resident) && topOf(resident).y > topOf(newcomer).y) {
            return orientation(at, topOf(resident), vertexAt(nextVertex(resident))) <= 0
        }
        if (!isHighest(newcomer) && topOf(newcomer).y > topOf(resident).y) {
            return orientation(at, topOf(newcomer), vertexAt(nextVertex(newcomer))) >= 0
        }
        val isLeft = isLeftBound[newcomer]
        if (bottomOf(resident).y != at.y || vertexAt(lowest[resident]).y != at.y) return isLeft
        if (isLeftBound[resident] != isLeft) return isLeft
        val partner = topOfPartner(resident)
        if (orientation(partner, bottomOf(resident), topOf(resident)) == 0) return true
        return (orientation(partner, at, topOfPartner(newcomer)) > 0) == isLeft
    }

    /** Puts an edge in its place. [finger] is the one put in before it at the same level: the search starts there where it can. */
    private fun insertLeft(e: Int, finger: Int) {
        touch(e)
        if (firstEdge == NONE) {
            firstEdge = e
            return
        }
        if (!isInOrder(firstEdge, e)) {
            next[e] = firstEdge
            previous[firstEdge] = e
            touch(firstEdge)
            firstEdge = e
            return
        }
        val isAfterFinger = finger != NONE && xNow(finger) < xNow(e) && (previous[finger] == NONE || xNow(previous[finger]) < xNow(e))
        var before = if (isAfterFinger) finger else edgeNear(e)
        while (next[before] != NONE && isInOrder(next[before], e)) before = next[before]
        columns[columnOf(e)] = e
        if (joinedTo[before] == RIGHT) before = next[before]
        insertRight(before, e)
    }

    /** An edge that lies before [e] and most often close to it: walking all the way from the first one takes long on wide polygons. */
    private fun edgeNear(e: Int): Int {
        var column = columnOf(e)
        while (column >= 0 && !isPlaced(columns[column])) column--
        if (column < 0) return firstEdge
        var before = columns[column]
        while (previous[before] != NONE && xNow(before) >= xNow(e)) before = previous[before]
        return before
    }

    private fun isPlaced(e: Int) = e != NONE && (previous[e] != NONE || next[e] != NONE)

    private fun columnOf(e: Int) = ((xNow(e).toLong() - leftmost) / columnWidth).toInt()

    /** Splits the width of the input into columns. */
    private fun setColumns() {
        var least = Int.MAX_VALUE
        var most = Int.MIN_VALUE
        for (v in 0 until input.count) {
            val x = vertexAt(v).x
            if (x < least) least = x
            if (x > most) most = x
        }
        leftmost = least
        columns = IntArray(minOf(minima.size, MOST_COLUMNS)) { NONE }
        columnWidth = (most.toLong() - least) / columns.size + 1
    }

    private fun insertRight(before: Int, e: Int) {
        val after = next[before]
        next[e] = after
        if (after != NONE) {
            previous[after] = e
            touch(after)
        }
        previous[e] = before
        next[before] = e
        touch(e)
    }

    // Windings. An edge's winding is the larger one, away from zero, of the regions on its two sides.

    private fun setWinding(e: Int) {
        var other = previous[e]
        while (other != NONE && isClip[other] != isClip[e]) other = previous[other]
        if (other == NONE) {
            winding[e] = direction[e]
            other = firstEdge
        } else {
            winding[e] = when {
                fill == FillRule.EVEN_ODD -> direction[e]
                winding[other] * direction[other] < 0 -> when {
                    abs(winding[other]) <= 1 -> direction[e]
                    direction[other] * direction[e] < 0 -> winding[other]
                    else -> winding[other] + direction[e]
                }
                direction[other] * direction[e] < 0 -> winding[other]
                else -> winding[other] + direction[e]
            }
            otherWinding[e] = otherWinding[other]
            other = next[other]
        }
        while (other != e) {
            if (isClip[other] != isClip[e]) {
                otherWinding[e] = if (fill == FillRule.EVEN_ODD) 1 - otherWinding[e] else otherWinding[e] + direction[other]
            }
            other = next[other]
        }
    }

    private fun contributes(e: Int): Boolean {
        val isBoundary = when (fill) {
            FillRule.EVEN_ODD -> true
            FillRule.NON_ZERO -> abs(winding[e]) == 1
            FillRule.POSITIVE -> winding[e] == 1
        }
        if (!isBoundary) return false
        val isInOther = if (fill == FillRule.POSITIVE) otherWinding[e] > 0 else otherWinding[e] != 0
        return when (type) {
            ClipType.INTERSECTION -> isInOther
            ClipType.UNION -> !isInOther
            ClipType.DIFFERENCE -> isInOther == isClip[e]
            ClipType.XOR -> true
        }
    }

    /** What a winding counts for: how far it is into the filled part. */
    private fun depth(winding: Int) = if (fill == FillRule.POSITIVE) winding else abs(winding)

    // Rings.

    private fun hotBefore(e: Int): Int {
        var before = previous[e]
        while (before != NONE && !isHot(before)) before = previous[before]
        return before
    }

    private fun addPoint(at: Point, mark: Int, to: Ring): Int {
        val op = out.addPoint(at, mark, to)
        if (isCollecting) unmarked.add(op)
        return op
    }

    private fun startRing(e1: Int, e2: Int, at: Point, mark: Int, isNew: Boolean = false): Int {
        val started = out.addRing()
        ring[e1] = started
        ring[e2] = started
        val before = hotBefore(e1)
        val isFirstFront = if (before == NONE) isNew else isFront(before) != isNew
        if (before != NONE && isTree) out.setOwner(started, checkNotNull(ring[before]))
        started.frontEdge = if (isFirstFront) e1 else e2
        started.backEdge = if (isFirstFront) e2 else e1
        val op = addPoint(at, mark, started)
        started.points = op
        return op
    }

    /** Adds a point where the edge is. A ring's points go from the one of its front edge on to the one of its back edge. */
    private fun extend(e: Int, at: Point, mark: Int): Int {
        val to = checkNotNull(ring[e])
        val isFront = to.frontEdge == e
        val front = to.points
        val back = out.next[front]
        val near = if (isFront) front else back
        if (at == out.point(near)) return near
        val op = addPoint(at, mark, to)
        out.previous[back] = op
        out.previous[op] = front
        out.next[op] = back
        out.next[front] = op
        if (isFront) to.points = op
        return op
    }

    /** Closes a ring where its two edges meet, or joins the two rings of the edges. */
    private fun finishRing(e1: Int, e2: Int, at: Point, mark: Int): Int {
        if (joinedTo[e1] != NOT_JOINED) unjoin(e1, at, mark)
        if (joinedTo[e2] != NOT_JOINED) unjoin(e2, at, mark)
        if (isFront(e1) == isFront(e2)) {
            hasFailed = true
            return NONE
        }
        val op = extend(e1, at, mark)
        val first = checkNotNull(ring[e1])
        val second = checkNotNull(ring[e2])
        if (first === second) {
            first.points = op
            if (isTree) {
                val before = hotBefore(e1)
                first.isSweepRing = true
                first.isSweepOuter = isFront(e1)
                if (before == NONE) first.owner = null else out.setOwner(first, checkNotNull(ring[before]))
            }
            ring[first.frontEdge] = null
            ring[first.backEdge] = null
            first.frontEdge = NONE
            first.backEdge = NONE
            first.owner?.let { if (it.frontEdge == NONE) first.owner = out.real(it) }
        } else if (first.number < second.number) {
            joinRings(e1, e2)
        } else {
            joinRings(e2, e1)
        }
        return op
    }

    /** Joins the ring of [e2] to that of [e1]; the two edges are done with them. */
    private fun joinRings(e1: Int, e2: Int) {
        val to = checkNotNull(ring[e1])
        val from = checkNotNull(ring[e2])
        val toStart = to.points
        val fromStart = from.points
        val toEnd = out.next[toStart]
        val fromEnd = out.next[fromStart]
        out.previous[fromEnd] = toStart
        out.next[toStart] = fromEnd
        out.next[fromStart] = toEnd
        out.previous[toEnd] = fromStart
        if (to.frontEdge == e1) {
            to.points = fromStart
            to.frontEdge = from.frontEdge
            if (to.frontEdge != NONE) ring[to.frontEdge] = to
        } else {
            to.backEdge = from.backEdge
            if (to.backEdge != NONE) ring[to.backEdge] = to
        }
        from.frontEdge = NONE
        from.backEdge = NONE
        from.points = NONE
        out.setOwner(from, to)
        from.isJoined = true
        ring[e1] = null
        ring[e2] = null
    }

    private fun swapRings(e1: Int, e2: Int) {
        val first = ring[e1]
        val second = ring[e2]
        if (first === second) {
            if (first != null) first.frontEdge = first.backEdge.also { first.backEdge = first.frontEdge }
            return
        }
        if (first != null) if (first.frontEdge == e1) first.frontEdge = e2 else first.backEdge = e2
        if (second != null) if (second.frontEdge == e2) second.frontEdge = e1 else second.backEdge = e1
        ring[e1] = second
        ring[e2] = first
    }

    // Edges that run along each other.

    private fun unjoin(e: Int, at: Point, mark: Int) {
        val left = if (joinedTo[e] == RIGHT) e else previous[e]
        val right = next[left]
        joinedTo[left] = NOT_JOINED
        joinedTo[right] = NOT_JOINED
        startRing(left, right, at, mark, isNew = true)
    }

    private fun joinLeft(e: Int, at: Point, mark: Int, isCrossing: Boolean = false) {
        val before = previous[e]
        if (before == NONE || !canJoin(before, e, at)) return
        if (isCrossing) {
            if (squaredLineDistance(at, bottomOf(before), topOf(before)) > JOIN_REACH_LEFT) return
        } else if (xNow(e) != xNow(before)) {
            return
        }
        if (orientation(topOf(e), at, topOf(before)) == 0) join(before, e, e, at, mark)
    }

    private fun joinRight(e: Int, at: Point, mark: Int, isCrossing: Boolean = false) {
        val after = next[e]
        if (after == NONE || !canJoin(e, after, at)) return
        if (isCrossing) {
            if (squaredLineDistance(at, bottomOf(after), topOf(after)) > JOIN_REACH_RIGHT) return
        } else if (xNow(e) != xNow(after)) {
            return
        }
        if (orientation(topOf(e), at, topOf(after)) == 0) join(e, after, e, at, mark)
    }

    private fun canJoin(left: Int, right: Int, at: Point): Boolean {
        if (!isHot(left) || !isHot(right) || isLevel(left) || isLevel(right)) return false
        val isTrivial = (at.y < topOf(left).y + 2L || at.y < topOf(right).y + 2L) && (bottomOf(left).y > at.y || bottomOf(right).y > at.y)
        return !isTrivial
    }

    private fun join(left: Int, right: Int, e: Int, at: Point, mark: Int) {
        val first = checkNotNull(ring[left])
        val second = checkNotNull(ring[right])
        // A filled region between the edges ends here, and linking their ends without this point would cut it off.
        if (first !== second && first.frontEdge == left) extend(e, at, mark)
        when {
            first === second -> finishRing(left, right, at, mark)
            first.number < second.number -> joinRings(left, right)
            else -> joinRings(right, left)
        }
        joinedTo[left] = RIGHT
        joinedTo[right] = LEFT
    }

    // Crossings.

    /** What happens to the windings and the rings where [e1] and [e2] cross. */
    private fun cross(e1: Int, e2: Int, at: Point, mark: Int) {
        if (joinedTo[e1] != NOT_JOINED) unjoin(e1, at, mark)
        if (joinedTo[e2] != NOT_JOINED) unjoin(e2, at, mark)
        crossWindings(e1, e2)
        val depth1 = depth(winding[e1])
        val depth2 = depth(winding[e2])
        val isEdge1 = depth1 == 0 || depth1 == 1
        val isEdge2 = depth2 == 0 || depth2 == 1
        if ((!isHot(e1) && !isEdge1) || (!isHot(e2) && !isEdge2)) return
        if (isHot(e1) && isHot(e2)) {
            if (!isEdge1 || !isEdge2 || (isClip[e1] != isClip[e2] && type != ClipType.XOR)) {
                remark(finishRing(e1, e2, at, mark), e1, e2)
            } else if (isFront(e1) || ring[e1] === ring[e2]) {
                val last = finishRing(e1, e2, at, mark)
                val first = startRing(e1, e2, at, mark)
                remark(last, e1, e2)
                remark(first, e1, e2)
            } else {
                val first = extend(e1, at, mark)
                val second = extend(e2, at, mark)
                remark(first, e1, e2)
                remark(second, e1, e2)
                swapRings(e1, e2)
            }
        } else if (isHot(e1) || isHot(e2)) {
            remark(extend(if (isHot(e1)) e1 else e2, at, mark), e1, e2)
            swapRings(e1, e2)
        } else if (startsRing(e1, e2, depth1, depth2)) {
            remark(startRing(e1, e2, at, mark), e1, e2)
        }
    }

    private fun crossWindings(e1: Int, e2: Int) {
        if (isClip[e1] == isClip[e2]) {
            if (fill == FillRule.EVEN_ODD) {
                winding[e1] = winding[e2].also { winding[e2] = winding[e1] }
                return
            }
            winding[e1] = if (winding[e1] + direction[e2] == 0) -winding[e1] else winding[e1] + direction[e2]
            winding[e2] = if (winding[e2] - direction[e1] == 0) -winding[e2] else winding[e2] - direction[e1]
        } else if (fill == FillRule.EVEN_ODD) {
            otherWinding[e1] = if (otherWinding[e1] == 0) 1 else 0
            otherWinding[e2] = if (otherWinding[e2] == 0) 1 else 0
        } else {
            otherWinding[e1] += direction[e2]
            otherWinding[e2] -= direction[e1]
        }
    }

    private fun startsRing(e1: Int, e2: Int, depth1: Int, depth2: Int): Boolean {
        if (isClip[e1] != isClip[e2]) return true
        if (depth1 != 1 || depth2 != 1) return false
        val other1 = depth(otherWinding[e1])
        val other2 = depth(otherWinding[e2])
        return when (type) {
            ClipType.UNION -> other1 <= 0 && other2 <= 0
            ClipType.DIFFERENCE -> if (isClip[e1]) other1 > 0 && other2 > 0 else other1 <= 0 && other2 <= 0
            ClipType.XOR -> true
            ClipType.INTERSECTION -> other1 > 0 && other2 > 0
        }
    }

    /** Marks a point as the crossing of two edges, the one of the subject taken first. */
    private fun remark(op: Int, e1: Int, e2: Int) {
        if (marks == null || op == NONE) return
        for (i in unmarked.indices) if (unmarked[i] == op) unmarked[i] = NONE
        val first = if (isClip[e1]) e2 else e1
        val second = if (isClip[e1]) e1 else e2
        out.mark[op] = marks.at(bottomMark[first], topMark[first], bottomMark[second], topMark[second])
    }

    private fun startCollecting() {
        isCollecting = marks != null
    }

    private fun markCollected(e1: Int, e2: Int) {
        isCollecting = false
        for (i in unmarked.indices) if (unmarked[i] != NONE) remark(unmarked[i], e1, e2)
        unmarked.clear()
    }

    private fun doCrossings(y: Int) {
        val isInOrder = isStillInOrder(y)
        level = y
        if (isInOrder) return
        findStretches()
        crossings = 0
        sortStretches(y)
        processCrossings()
    }

    /**
     * Whether no edge comes to lie before the one before it on the way up to [y]. For each edge it is known from where on
     * that can happen, so most are not looked at.
     */
    private fun isStillInOrder(y: Int): Boolean {
        val from = level
        val count = touched.size
        // An edge that changed may do so for the one after it too.
        for (i in 0 until count) {
            val after = next[touched[i]]
            if (after != NONE) touch(after)
        }
        var kept = 0
        var isInOrder = true
        val all = touched.size
        for (i in 0 until all) {
            val e = touched[i]
            isTouched[e] = false
            check[e] = ++checkCount
            if (previous[e] == NONE) continue
            val at = firstDoubt(previous[e], e, from)
            if (at >= y) {
                touched[kept++] = e
            } else if (at != NO_LEVEL) {
                checks.add(at, e, checkCount)
            }
        }
        touched.truncate(kept)
        while (!checks.isEmpty() && checks.firstLevel() >= y) {
            val e = checks.firstEdge()
            if (checks.firstNote() == check[e]) touched.add(e)
            checks.removeFirst()
        }
        level = y
        for (i in touched.indices) {
            val e = touched[i]
            isTouched[e] = true
            if (xNow(previous[e]) > xNow(e)) isInOrder = false
        }
        return isInOrder
    }

    /** The first level above [from] where [right] may come to lie before [left], or [NO_LEVEL] if it can not while both last. */
    private fun firstDoubt(left: Int, right: Int, from: Int): Int {
        val leftSlope = slope[left]
        val rightSlope = slope[right]
        val a = bottomOf(left)
        val b = bottomOf(right)
        if (leftSlope == 0.0 && rightSlope == 0.0 && a.x <= b.x) return NO_LEVEL
        val lead = (a.x.toDouble() - b.x) + leftSlope * (from.toDouble() - a.y) - rightSlope * (from.toDouble() - b.y)
        val gain = rightSlope - leftSlope
        if (lead + gain > -DOUBT) return from - 1
        if (gain <= 0) return NO_LEVEL
        val level = from - floor((-DOUBT - lead) / gain)
        return if (level < maxOf(topOf(left).y, topOf(right).y)) NO_LEVEL else level.toInt()
    }

    /**
     * Notes the stretches of edges that are out of order at the top of the band. Those start at a touched edge, so the
     * others are only counted.
     */
    private fun findStretches() {
        stretchFrom.clear()
        stretchTo.clear()
        stretchLargest.clear()
        stretchFirst.clear()
        var largest = Int.MIN_VALUE
        var place = 0
        var e = firstEdge
        var left = touched.size
        var isBehind = false
        while (e != NONE && (left > 0 || isBehind)) {
            if (isTouched[e]) {
                left--
                if (!isBehind) largest = xNow(previous[e])
                isBehind = true
            }
            if (isBehind) {
                val here = xNow(e)
                isBehind = here < largest
                if (isBehind) addToStretch(e, place, largest)
            }
            e = next[e]
            place++
        }
    }

    /** Grows or starts the stretch that ends at [e] so that it holds each edge before it that is farther right. */
    private fun addToStretch(e: Int, place: Int, largest: Int) {
        var from = place
        var first = e
        while (true) {
            val base = if (stretchFrom.isEmpty()) 0 else stretchTo.last()
            while (from > base && xNow(previous[first]) > x[e]) {
                first = previous[first]
                from--
            }
            if (from > base || stretchFrom.isEmpty() || stretchLargest.last() <= x[e]) break
            from = stretchFrom.removeLast()
            first = stretchFirst.removeLast()
            stretchTo.removeLast()
            stretchLargest.removeLast()
        }
        stretchFrom.add(from)
        stretchTo.add(place + 1)
        stretchLargest.add(largest)
        stretchFirst.add(first)
    }

    /**
     * Merge sorts the stretches by x. Each pair that changes places is a crossing. The blocks are the same whatever the
     * stretches, so that crossings at one point always come in the same order.
     */
    private fun sortStretches(y: Int) {
        if (order.size < stretchTo.last()) order = IntArray(maxOf(stretchTo.last(), order.size * 2))
        for (s in stretchFrom.indices) {
            var e = stretchFirst[s]
            for (place in stretchFrom[s] until stretchTo[s]) {
                order[place] = e
                e = next[e]
            }
        }
        var half = 1
        while (stretchFrom.isNotEmpty()) {
            val block = half * 2
            var kept = 0
            for (s in stretchFrom.indices) {
                val from = stretchFrom[s]
                val to = stretchTo[s]
                var middle = from / block * block + half
                if (middle <= from) middle += block
                while (middle < to) {
                    mergeOrder(maxOf(from, middle - half), middle, minOf(to, middle + half), y)
                    middle += block
                }
                if (from / block != (to - 1) / block) {
                    stretchFrom[kept] = from
                    stretchTo[kept] = to
                    kept++
                }
            }
            stretchFrom.truncate(kept)
            stretchTo.truncate(kept)
            half = block
        }
    }

    private fun mergeOrder(from: Int, middle: Int, to: Int, y: Int) {
        if (x[order[middle - 1]] <= x[order[middle]]) return
        var left = from
        var right = middle
        while (left < right && right < to) {
            val e = order[right]
            if (x[e] < x[order[left]]) {
                for (i in right downTo left + 1) {
                    addCrossing(order[i - 1], e, y)
                    order[i] = order[i - 1]
                }
                order[left] = e
                right++
            }
            left++
        }
    }

    private fun addCrossing(e1: Int, e2: Int, y: Int) {
        val lines = crossingPoint(bottomOf(e1), topOf(e1), bottomOf(e2), topOf(e2)) ?: Point(x[e1], y)
        val at = if (lines.y > bandBottom || lines.y < y) pulledIntoBand(lines, e1, e2, y) else lines
        if (crossings == crossingLeft.size) {
            crossingLeft = crossingLeft.copyOf(crossings * 2)
            crossingRight = crossingRight.copyOf(crossings * 2)
            crossingKey = crossingKey.copyOf(crossings * 2)
            crossingAt = crossingAt.copyOf(crossings * 2)
        }
        crossingLeft[crossings] = e1
        crossingRight[crossings] = e2
        crossingAt[crossings] = at.packed
        crossingKey[crossings++] = sweepKey(at)
    }

    /** Rounding can put a crossing just outside the band. */
    private fun pulledIntoBand(at: Point, e1: Int, e2: Int, y: Int): Point {
        val steep1 = abs(slope[e1])
        val steep2 = abs(slope[e2])
        if (steep1 > FLAT || steep2 > FLAT) {
            // Nearly level edges can meet far beyond the band, so the flatter one is followed only within it.
            val e = if (steep1 > steep2) e1 else e2
            val near = nearestOn(at, Point(xAt(e, bandBottom).toInt(), bandBottom), Point(xAt(e, y).toInt(), y))
            return Point(near.x, near.y.coerceIn(y, bandBottom))
        }
        val level = if (at.y < y) y else bandBottom
        return Point(xAt(if (steep1 < steep2) e1 else e2, level).toInt(), level)
    }

    private fun nearestOn(p: Point, a: Point, b: Point): Point {
        if (a == b) return a
        val dx = b.x.toDouble() - a.x
        val dy = b.y.toDouble() - a.y
        val along = (((p.x.toDouble() - a.x) * dx + (p.y.toDouble() - a.y) * dy) / (dx * dx + dy * dy)).coerceIn(0.0, 1.0)
        return Point(a.x + (along * dx).nearestEven().toInt(), a.y + (along * dy).nearestEven().toInt())
    }

    /** Does the crossings from the bottom up, each when its two edges are beside each other. */
    private fun processCrossings() {
        val turns = IntArray(crossings) { it }
        turns.sortByKeys(crossingKey)
        for (i in turns.indices) {
            if (!isAdjacent(turns[i])) {
                var k = i + 1
                while (!isAdjacent(turns[k])) k++
                turns[i] = turns[k].also { turns[k] = turns[i] }
            }
            val e1 = crossingLeft[turns[i]]
            val e2 = crossingRight[turns[i]]
            val at = Point(crossingAt[turns[i]])
            startCollecting()
            cross(e1, e2, at, 0)
            swap(e1, e2)
            joinLeft(e2, at, 0, isCrossing = true)
            joinRight(e1, at, 0, isCrossing = true)
            markCollected(e1, e2)
        }
    }

    private fun isAdjacent(crossing: Int): Boolean {
        val e1 = crossingLeft[crossing]
        val e2 = crossingRight[crossing]
        return next[e1] == e2 || previous[e1] == e2
    }

    // Level edges.

    /** Drops the vertices along a level run; where points in line are kept only spikes go. */
    private fun followLevel(e: Int) {
        var isMoved = false
        while (vertexAt(nextVertex(e)).y == topOf(e).y) {
            val v = nextVertex(e)
            val p = vertexAt(v)
            if (keepInLine && (p.x < topOf(e).x) != (bottomOf(e).x < topOf(e).x)) break
            topVertex[e] = v
            top[e] = p.packed
            topMark[e] = input.mark[v]
            isMoved = true
            if (isHighest(e)) break
        }
        if (isMoved) setSlope(e)
    }

    /** Goes on to the next edge of the bound. */
    private fun advance(e: Int) {
        bottom[e] = top[e]
        bottomMark[e] = topMark[e]
        val v = nextVertex(e)
        topVertex[e] = v
        top[e] = input.at[v]
        topMark[e] = input.mark[v]
        val at = bottomOf(e)
        val mark = bottomMark[e]
        setX(e, at.x)
        setSlope(e)
        touch(e)
        if (joinedTo[e] != NOT_JOINED) unjoin(e, at, mark)
        if (isLevel(e)) {
            followLevel(e)
            return
        }
        levels.add(topOf(e).y, e)
        // Rounded places can hide that edges from one point are in the wrong order.
        var before = previous[e]
        while (before != NONE && bottomOf(before) == at && !isLevel(before) && orientation(topOf(before), at, topOf(e)) > 0) {
            cross(before, e, at, mark)
            swap(before, e)
            before = previous[e]
        }
        var after = next[e]
        while (after != NONE && bottomOf(after) == at && !isLevel(after) && orientation(topOf(after), at, topOf(e)) < 0) {
            cross(e, after, at, mark)
            swap(e, after)
            after = next[e]
        }
        joinLeft(e, at, mark)
        joinRight(e, at, mark, isCrossing = true)
    }

    /** The highest point at this level that the bound of a level edge ends in, or [NONE] where it goes on up. */
    private fun levelEnd(e: Int): Int {
        var v = topVertex[e]
        val y = vertexAt(v).y
        val steps = if (direction[e] > 0) input.next else input.previous
        while (vertexAt(steps[v]).y == y) v = steps[v]
        return if (input.isHighest(v)) v else NONE
    }

    private fun doLevelEdge(e: Int) {
        val y = bottomOf(e).y
        val end = levelEnd(e)
        if (isHot(e)) levelRuns.add(extend(e, Point(xNow(e), y), bottomMark[e]))
        while (true) {
            val goesRight: Boolean
            val limit: Int
            if (bottomOf(e).x == topOf(e).x) {
                limit = xNow(e)
                var other = next[e]
                while (other != NONE && topVertex[other] != end) other = next[other]
                goesRight = other != NONE
            } else {
                limit = topOf(e).x
                goesRight = xNow(e) < limit
            }
            var other = if (goesRight) next[e] else previous[e]
            while (other != NONE) {
                if (end != NONE && topVertex[other] == end) {
                    finishLevelEdge(e, other, end, goesRight)
                    return
                }
                if (end != topVertex[e] && isPastEnd(e, other, limit, goesRight)) break
                val at = Point(xNow(other), y)
                startCollecting()
                if (goesRight) {
                    cross(e, other, at, 0)
                    swap(e, other)
                    joinLeft(other, at, 0)
                    markCollected(e, other)
                } else {
                    cross(other, e, at, 0)
                    swap(other, e)
                    joinRight(other, at, 0)
                    markCollected(other, e)
                }
                setX(e, xNow(other))
                other = if (goesRight) next[e] else previous[e]
                ring[e]?.let { levelRuns.add(if (it.frontEdge == e) it.points else out.next[it.points]) }
            }
            if (vertexAt(nextVertex(e)).y != topOf(e).y) break
            if (isHot(e)) extend(e, topOf(e), topMark[e])
            advance(e)
        }
        if (isHot(e)) levelRuns.add(extend(e, topOf(e), topMark[e]))
        advance(e)
    }

    /** Whether a level edge that does not end the bound ends before it gets to [other]. */
    private fun isPastEnd(e: Int, other: Int, limit: Int, goesRight: Boolean): Boolean {
        if (if (goesRight) xNow(other) > limit else xNow(other) < limit) return true
        if (xNow(other) != topOf(e).x || isLevel(other)) return false
        val after = vertexAt(nextVertex(e))
        val there = xAt(other, after.y)
        return if (goesRight) there >= after.x else there <= after.x
    }

    private fun finishLevelEdge(e: Int, other: Int, end: Int, goesRight: Boolean) {
        if (isHot(e)) {
            if (joinedTo[other] != NOT_JOINED) unjoin(other, topOf(other), topMark[other])
            while (topVertex[e] != end) {
                extend(e, topOf(e), topMark[e])
                advance(e)
            }
            if (goesRight) finishRing(e, other, topOf(e), topMark[e]) else finishRing(other, e, topOf(e), topMark[e])
        }
        removeEdge(other)
        removeEdge(e)
    }

    // Tops.

    /** Only the edges that end here change, and nothing they do changes the order of those still to come. */
    private fun doTops() {
        if (ending.size > 1) orderEnding()
        for (i in ending.indices) {
            val e = ending[i]
            val isGone = previous[e] == NONE && next[e] == NONE && e != firstEdge
            if (!isGone) if (isHighest(e)) finishBound(e) else passVertex(e)
        }
    }

    /** Puts the edges that end at this level in order from the left. */
    private fun orderEnding() {
        if (ending.size > FEW) {
            val places = ending.toIntArray()
            if (endingKeys.size < rows) endingKeys = LongArray(next.size)
            for (e in places) endingKeys[e] = topOf(e).x.toLong()
            places.sortByKeys(endingKeys)
            for (i in places.indices) ending[i] = places[i]
        } else {
            for (i in 1 until ending.size) {
                val e = ending[i]
                var k = i
                while (k > 0 && topOf(ending[k - 1]).x > topOf(e).x) ending[k] = ending[--k]
                ending[k] = e
            }
        }
        var from = 0
        while (from < ending.size) {
            val at = topOf(ending[from])
            var to = from + 1
            while (to < ending.size && topOf(ending[to]) == at) to++
            if (to - from > 1) orderEndingAt(at, from, to)
            from = to
        }
    }

    /** Edges that end in one point are beside each other, with none but others through that point between them. */
    private fun orderEndingAt(at: Point, from: Int, to: Int) {
        var e = ending[from]
        while (previous[e] != NONE && xNow(previous[e]) == at.x) e = previous[e]
        var i = from
        while (i < to && e != NONE) {
            if (topOf(e) == at) ending[i++] = e
            e = next[e]
        }
    }

    private fun passVertex(e: Int) {
        if (isHot(e)) extend(e, topOf(e), topMark[e])
        advance(e)
        if (isLevel(e)) pushLevelEdge(e)
    }

    /** Ends two bounds in the highest point they share. */
    private fun finishBound(e: Int) {
        var partner = next[e]
        while (partner != NONE && topVertex[partner] != topVertex[e]) partner = next[partner]
        // The partner is a level edge, which ends both when its turn comes.
        if (partner == NONE) return
        val at = topOf(e)
        val mark = topMark[e]
        if (joinedTo[e] != NOT_JOINED) unjoin(e, at, mark)
        if (joinedTo[partner] != NOT_JOINED) unjoin(partner, topOf(partner), topMark[partner])
        while (next[e] != partner) {
            val other = next[e]
            cross(e, other, at, mark)
            swap(e, other)
        }
        if (isHot(e)) finishRing(e, partner, at, mark)
        removeEdge(e)
        removeEdge(partner)
    }

    // Level runs of two rings, or of one, that lie along each other.

    private class LevelRun(var left: Int, val right: Int, val goesRight: Boolean)

    private fun levelRunAt(op: Int): LevelRun? {
        val held = out.ringAt(op)
        val y = out.point(op).y
        var from = op
        var to = op
        if (held.frontEdge != NONE) {
            val front = held.points
            val back = out.next[front]
            while (from != back && out.point(out.previous[from]).y == y) from = out.previous[from]
            while (to != front && out.point(out.next[to]).y == y) to = out.next[to]
        } else {
            while (out.previous[from] != to && out.point(out.previous[from]).y == y) from = out.previous[from]
            while (out.next[to] != from && out.point(out.next[to]).y == y) to = out.next[to]
        }
        val fromX = out.point(from).x
        val toX = out.point(to).x
        if (fromX == toX) return null
        val run = if (fromX < toX) LevelRun(from, to, true) else LevelRun(to, from, false)
        return if (usedLefts.add(run.left)) run else null
    }

    private val usedLefts = mutableSetOf<Int>()

    private fun joinLevelRuns() {
        val runs = mutableListOf<LevelRun>()
        levelRuns.forEach { op -> levelRunAt(op)?.let { runs.add(it) } }
        if (runs.size < 2) return
        runs.sortBy { out.point(it.left).x }
        for (i in runs.indices) {
            val first = runs[i]
            for (k in i + 1 until runs.size) {
                val second = runs[k]
                if (xOf(second.left) >= xOf(first.right)) continue
                if (second.goesRight == first.goesRight || xOf(second.right) <= xOf(first.left)) continue
                val y = out.point(first.left).y
                first.left = walk(first.left, xOf(second.left), y, isForward = first.goesRight)
                second.left = walk(second.left, xOf(first.left), y, isForward = !first.goesRight)
                val (forward, backward) = if (first.goesRight) first to second else second to first
                joinFirsts.add(duplicate(forward.left, isAfter = true))
                joinSeconds.add(duplicate(backward.left, isAfter = false))
            }
        }
    }

    private fun xOf(op: Int) = out.point(op).x

    /** Goes along a level run as far as [limit]. */
    private fun walk(from: Int, limit: Int, y: Int, isForward: Boolean): Int {
        var op = from
        while (true) {
            val after = if (isForward) out.next[op] else out.previous[op]
            if (out.point(after).y != y || xOf(after) > limit) return op
            op = after
        }
    }

    private fun duplicate(op: Int, isAfter: Boolean): Int {
        val copy = addPoint(out.point(op), out.mark[op], out.rings[out.ringOf[op]])
        val before = if (isAfter) op else out.previous[op]
        val after = if (isAfter) out.next[op] else op
        out.previous[copy] = before
        out.next[copy] = after
        out.next[before] = copy
        out.previous[after] = copy
        return copy
    }

    private fun joinRings() {
        for (j in joinFirsts.indices) {
            val op1 = joinFirsts[j]
            val op2 = joinSeconds[j]
            val first = out.ringAt(op1)
            val second = out.ringAt(op2)
            val after = out.next[op1]
            val before = out.previous[op2]
            out.next[op1] = op2
            out.previous[op2] = op1
            out.previous[after] = before
            out.next[before] = after
            if (first === second) splitRing(first, op1, after) else mergeRing(first, second)
        }
    }

    /** Linking two places of one ring makes two rings of it. */
    private fun splitRing(first: Ring, op1: Int, after: Int) {
        first.isSweepRing = false
        val second = out.addRing()
        second.points = after
        out.setRing(second)
        if (out.ringOf[first.points] == second.number) {
            first.points = op1
            out.ringOf[op1] = first.number
        }
        second.owner = first
        if (!isTree) return
        if (out.contains(outer = second.points, inner = first.points)) {
            first.points = second.points.also { second.points = first.points }
            out.setRing(first)
            out.setRing(second)
        } else if (!out.contains(outer = first.points, inner = second.points)) {
            second.owner = first.owner
        }
        first.splits = (first.splits ?: mutableListOf()).also { it.add(second) }
    }

    private fun mergeRing(first: Ring, second: Ring) {
        if (!second.isSweepRing || first.isSweepOuter != second.isSweepOuter) first.isSweepRing = false
        // What the sweep found beside the second ring tells nothing about the first.
        second.isSweepRing = false
        second.points = NONE
        if (!isTree) {
            second.owner = first
            return
        }
        out.setOwner(second, first)
        val splits = second.splits ?: return
        val all = first.splits ?: mutableListOf<Ring>().also { first.splits = it }
        splits.filterTo(all) { it !== first }
        splits.clear()
    }

    private companion object {
        const val FIRST_ROOM = 32
        const val MOST_COLUMNS = 512
        const val NOT_JOINED: Byte = 0
        const val LEFT: Byte = 1
        const val RIGHT: Byte = 2

        /** How far, squared, a crossing may be off the other edge for the two to run along each other. */
        const val JOIN_REACH_LEFT = 0.25
        const val JOIN_REACH_RIGHT = 0.35

        /** An edge that goes this far sideways for each unit up is as good as level. */
        const val FLAT = 100.0

        /** Edges that are this close may be in either order once their places are rounded. */
        const val DOUBT = 1e-3
        const val NO_LEVEL = Int.MIN_VALUE
        const val FEW = 16
    }
}

/** Levels still to come, each with an edge and a note on it, largest first. */
private class SweepQueue {
    private var heap = LongArray(FIRST_ROOM)
    private var notes = IntArray(FIRST_ROOM)
    private var size = 0

    fun isEmpty(): Boolean = size == 0
    fun firstLevel(): Int = (heap[0] shr Int.SIZE_BITS).toInt()
    fun firstEdge(): Int = heap[0].toInt()
    fun firstNote(): Int = notes[0]

    fun add(level: Int, edge: Int, note: Int = 0) {
        if (size == heap.size) {
            heap = heap.copyOf(size * 2)
            notes = notes.copyOf(size * 2)
        }
        val key = (level.toLong() shl Int.SIZE_BITS) or edge.toLong()
        var i = size++
        while (i > 0) {
            val parent = (i - 1) / 2
            if (heap[parent] >= key) break
            move(parent, i)
            i = parent
        }
        heap[i] = key
        notes[i] = note
    }

    fun removeFirst() {
        val last = heap[--size]
        val note = notes[size]
        var i = 0
        while (true) {
            var child = 2 * i + 1
            if (child >= size) break
            if (child + 1 < size && heap[child + 1] > heap[child]) child++
            if (heap[child] <= last) break
            move(child, i)
            i = child
        }
        heap[i] = last
        notes[i] = note
    }

    private fun move(from: Int, to: Int) {
        heap[to] = heap[from]
        notes[to] = notes[from]
    }

    private companion object {
        const val FIRST_ROOM = 64
    }
}
