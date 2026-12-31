package dittotrace.geometry

/**
 * Clips polygons with polygons: a level line sweeps up over all edges at once, from the largest y to the smallest, and
 * keeps the edges that cross it in order from left to right. Results do not depend on the order the paths are given in
 * but for the choice among equal ones.
 *
 * The edges, points and vertices are rows of arrays and not objects, so that a clip leaves almost nothing to collect.
 */
internal class Clipper(internal val marks: CrossingMarks? = null) {
    internal val input = ClipInput()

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
        return if (ClipSweep(rings).run()) rings else null
    }
}

/** The sweep itself. Edges are numbers, and [NONE] is no edge. */
internal class ClipSweep(internal val out: ClipRings) {
    internal val input = out.input
    internal val fill = out.fill
    internal val isTree = out.isTree
    internal val marks = out.marks

    // The table of edges. A bound is a run of edges going up from a lowest point; one row follows it from edge to edge.
    internal var rows = 0
    private var freed = NONE
    internal var next = IntArray(FIRST_ROOM)
    internal var previous = IntArray(FIRST_ROOM)
    internal var x = IntArray(FIRST_ROOM)
    internal var slope = DoubleArray(FIRST_ROOM)
    internal var bottom = LongArray(FIRST_ROOM)
    internal var top = LongArray(FIRST_ROOM)
    internal var bottomMark = IntArray(FIRST_ROOM)
    internal var topMark = IntArray(FIRST_ROOM)

    /** The level that [x] was last set for. */
    private var levelOfX = IntArray(FIRST_ROOM)

    /** For each column of the plane the edge that was last put in there, which can have moved or gone since. */
    internal lateinit var columns: IntArray
    internal var columnWidth = 1L
    internal var leftmost = 0

    /** The level from where on an edge has to be looked at against the one before it, or [NO_LEVEL]. */
    internal var doubt = IntArray(FIRST_ROOM)
    internal var isTouched = BooleanArray(FIRST_ROOM)

    /** 1 where the path goes the way of the sweep and -1 where it goes against it. */
    internal var direction = IntArray(FIRST_ROOM)
    internal var winding = IntArray(FIRST_ROOM)
    internal var otherWinding = IntArray(FIRST_ROOM)
    internal var isLeftBound = BooleanArray(FIRST_ROOM)
    internal var isClip = BooleanArray(FIRST_ROOM)

    /** [LEFT] or [RIGHT] for an edge that runs along the one beside it, so that neither is a boundary, or 0. */
    internal var joinedTo = ByteArray(FIRST_ROOM)
    private var nextLevel = IntArray(FIRST_ROOM)
    internal var ring = arrayOfNulls<Ring>(FIRST_ROOM)
    internal var topVertex = IntArray(FIRST_ROOM)
    internal var lowest = IntArray(FIRST_ROOM)

    internal var firstEdge = NONE
    internal var firstLevel = NONE
    internal var bandBottom = 0

    /** Where the sweep is: the level that [xNow] is asked for. */
    internal var level = 0

    /** The levels where edges end, and the edges that end at the current one. */
    internal val levels = SweepQueue()
    internal val ending = IntList()
    internal var endingKeys = LongArray(0)

    /** The levels where an edge can come to lie before the one that is before it, and the edges that need to be looked at again. */
    internal val checks = SweepQueue()
    internal val touched = IntList()
    internal lateinit var minima: IntArray
    internal var nextMinimum = 0

    internal val levelRuns = IntList()
    internal val joinFirsts = IntList()
    internal val joinSeconds = IntList()

    internal var crossingLeft = IntArray(FIRST_ROOM)
    internal var crossingRight = IntArray(FIRST_ROOM)
    internal var crossingKey = LongArray(FIRST_ROOM)
    internal var crossingAt = LongArray(FIRST_ROOM)
    internal var crossings = 0

    internal var order = IntArray(FIRST_ROOM)

    // Stretches of the edges that are out of order: from and to are places in the order.
    internal val stretchFrom = IntList()
    internal val stretchTo = IntList()
    internal val stretchLargest = IntList()
    internal val stretchFirst = IntList()

    /** Points made at a crossing that have no mark of their own yet. */
    internal val unmarked = IntList()
    internal var isCollecting = false

    /** Two edges on the same side of their rings met, which only rounding can cause. */
    internal var hasFailed = false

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
        if (!hasFailed) joinRuns()
        return !hasFailed
    }

    // Points and edges.

    internal fun setSlope(e: Int) {
        val from = bottomOf(e)
        val to = topOf(e)
        val dy = to.y.toDouble() - from.y
        slope[e] = when {
            dy != 0.0 -> (to.x.toDouble() - from.x) / dy
            to.x > from.x -> -Double.MAX_VALUE
            else -> Double.MAX_VALUE
        }
    }

    /** Where [e] is at the level of the sweep. Most edges are not asked at most levels. */
    internal fun xNow(e: Int): Int {
        if (levelOfX[e] != level) setX(e, xAt(e, level).toInt())
        return x[e]
    }

    internal fun setX(e: Int, to: Int) {
        x[e] = to
        levelOfX[e] = level
    }

    internal fun addEdge(vertex: Int, goes: Int, minimum: Int): Int {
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
        doubt = doubt.copyOf(size)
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

    internal fun removeEdge(e: Int) {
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
        doubt[e] = NO_LEVEL
        nextLevel[e] = freed
        freed = e
    }

    /** Swaps two edges, [left] being right before [right]. */
    internal fun swap(left: Int, right: Int) {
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
    internal fun touch(e: Int) {
        if (isTouched[e]) return
        isTouched[e] = true
        touched.add(e)
    }

    // The levels at which something happens.

    private fun sortMinima() {
        val keys = LongArray(input.minima.size) { sweepKey(vertexAt(input.minima[it])) }
        minima = IntArray(keys.size) { it }.also { it.sortByKeys(keys) }
    }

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

    internal fun pushLevelEdge(e: Int) {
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

    // Windings. An edge's winding is the larger one, away from zero, of the regions on its two sides.

    // Rings.

    // Edges that run along each other.

    // Crossings.

    // Level edges.

    // Tops.

    // Level runs of two rings, or of one, that lie along each other.

    internal val usedLefts = mutableSetOf<Int>()

    internal companion object {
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
        const val HALF = 0.5
        const val NO_LEVEL = Int.MIN_VALUE
        const val FEW = 16
    }
}
