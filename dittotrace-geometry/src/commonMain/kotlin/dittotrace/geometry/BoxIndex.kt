package dittotrace.geometry

/**
 * Boxes in a tree that is made once and then only read. The boxes lie along a curve that keeps neighbours together, 16 to
 * a node, so that a search looks at few nodes and all of the tree is two arrays.
 */
class BoxIndex private constructor(
    @PublishedApi internal val bounds: IntArray,
    @PublishedApi internal val ids: IntArray,
    @PublishedApi internal val levelStarts: IntArray,
) {
    val size: Int get() = ids.size

    @PublishedApi
    internal fun countAt(level: Int): Int = levelStarts[level + 1] - levelStarts[level]

    @PublishedApi
    internal fun meets(level: Int, index: Int, box: Box): Boolean {
        val at = 4 * (levelStarts[level] + index)
        return bounds[at] <= box.right && bounds[at + 2] >= box.left && bounds[at + 1] <= box.bottom && bounds[at + 3] >= box.top
    }

    @PublishedApi
    internal fun gap(level: Int, index: Int, box: Box): Long {
        val at = 4 * (levelStarts[level] + index)
        val dx = maxOf(bounds[at].toLong() - box.right, box.left.toLong() - bounds[at + 2], 0L)
        val dy = maxOf(bounds[at + 1].toLong() - box.bottom, box.top.toLong() - bounds[at + 3], 0L)
        // Past this the square of a distance does not fit; such boxes are far from anything asked for.
        return if (dx > FAR || dy > FAR) Long.MAX_VALUE else dx * dx + dy * dy
    }

    /** Calls [action] for each box that touches [box] until it returns false, and returns whether it never did. */
    inline fun all(box: Box, action: (Int) -> Boolean): Boolean = walk({ level, i -> meets(level, i, box) }, action)

    inline fun any(box: Box, action: (Int) -> Boolean): Boolean = !all(box) { !action(it) }

    inline fun forEach(box: Box, action: (Int) -> Unit) {
        all(box) {
            action(it)
            true
        }
    }

    /**
     * Calls [action] for each box whose squared distance to [box] is not above [limit], which may shrink on the way: the
     * search for the nearest of many.
     */
    inline fun forEachWithin(box: Box, limit: () -> Long, action: (Int) -> Unit) {
        walk({ level, i -> gap(level, i, box) <= limit() }) {
            action(it)
            true
        }
    }

    /** Goes through the tree without a stack: the nodes of a level are in the order of their parents. */
    @PublishedApi
    internal inline fun walk(enters: (Int, Int) -> Boolean, action: (Int) -> Boolean): Boolean {
        if (ids.isEmpty()) return true
        val top = levelStarts.size - 2
        var level = top
        var i = 0
        while (true) {
            if (enters(level, i)) {
                if (level > 0) {
                    level--
                    i *= NODE_SIZE
                    continue
                }
                if (!action(ids[i])) return false
            }
            i++
            while (i >= countAt(level) || i % NODE_SIZE == 0) {
                if (level == top) return true
                level++
                i = (i - 1) / NODE_SIZE + 1
            }
        }
    }

    companion object {
        @PublishedApi
        internal const val NODE_SIZE: Int = 16

        @PublishedApi
        internal const val FAR: Long = 2_000_000_000L

        /** An index of [count] boxes, each the smallest around two corners. */
        inline fun of(count: Int, corners: (Int, (Point, Point) -> Unit) -> Unit): BoxIndex {
            val bounds = IntArray(4 * count)
            for (i in 0 until count) {
                corners(i) { a, b ->
                    bounds[4 * i] = minOf(a.x, b.x)
                    bounds[4 * i + 1] = minOf(a.y, b.y)
                    bounds[4 * i + 2] = maxOf(a.x, b.x)
                    bounds[4 * i + 3] = maxOf(a.y, b.y)
                }
            }
            return of(bounds)
        }

        fun of(boxes: List<Box>): BoxIndex = of(boxes.size) { i, put -> put(boxes[i].origin, boxes[i].end) }

        /** The sides of a closed ring, or of an open line. */
        fun ofSides(points: PointList, closed: Boolean = true): BoxIndex =
            of(if (closed) points.size else maxOf(0, points.size - 1)) { i, put ->
                put(points[i], points[if (i + 1 == points.size) 0 else i + 1])
            }

        @PublishedApi
        internal fun of(boxes: IntArray): BoxIndex {
            val count = boxes.size / 4
            val order = IntArray(count) { it }
            if (count > NODE_SIZE) order.sortByKeys(curveKeys(boxes))
            val starts = IntList()
            starts.add(0)
            var total = count
            var level = count
            starts.add(total)
            while (level > NODE_SIZE) {
                level = (level + NODE_SIZE - 1) / NODE_SIZE
                total += level
                starts.add(total)
            }
            val bounds = IntArray(4 * total)
            for (i in 0 until count) boxes.copyInto(bounds, 4 * i, 4 * order[i], 4 * order[i] + 4)
            for (l in 1 until starts.size - 1) {
                for (node in 0 until starts[l + 1] - starts[l]) {
                    val from = starts[l - 1] + node * NODE_SIZE
                    merge(bounds, from, minOf(from + NODE_SIZE, starts[l]), starts[l] + node)
                }
            }
            return BoxIndex(bounds, order, starts.toIntArray())
        }

        private fun merge(bounds: IntArray, from: Int, to: Int, into: Int) {
            bounds.copyInto(bounds, 4 * into, 4 * from, 4 * from + 4)
            for (i in from + 1 until to) {
                bounds[4 * into] = minOf(bounds[4 * into], bounds[4 * i])
                bounds[4 * into + 1] = minOf(bounds[4 * into + 1], bounds[4 * i + 1])
                bounds[4 * into + 2] = maxOf(bounds[4 * into + 2], bounds[4 * i + 2])
                bounds[4 * into + 3] = maxOf(bounds[4 * into + 3], bounds[4 * i + 3])
            }
        }

        private fun curveKeys(boxes: IntArray): LongArray {
            val count = boxes.size / 4
            var left = Long.MAX_VALUE
            var top = Long.MAX_VALUE
            var right = Long.MIN_VALUE
            var bottom = Long.MIN_VALUE
            fun middle(i: Int, axis: Int) = boxes[4 * i + axis].toLong() + boxes[4 * i + axis + 2]
            for (i in 0 until count) {
                left = minOf(left, middle(i, 0))
                right = maxOf(right, middle(i, 0))
                top = minOf(top, middle(i, 1))
                bottom = maxOf(bottom, middle(i, 1))
            }
            val scaleX = CURVE_SIDE.toDouble() / maxOf(1L, right - left)
            val scaleY = CURVE_SIDE.toDouble() / maxOf(1L, bottom - top)
            return LongArray(count) {
                hilbert(((middle(it, 0) - left) * scaleX).toInt(), ((middle(it, 1) - top) * scaleY).toInt()).toLong()
            }
        }

        private const val CURVE_SIDE = 32767

        /** How far along the Hilbert curve through a square of 32768 by 32768 cells a cell is. */
        private fun hilbert(cellX: Int, cellY: Int): Int {
            var x = cellX
            var y = cellY
            var along = 0
            var side = (CURVE_SIDE + 1) / 2
            while (side > 0) {
                val isRight = if (x and side != 0) 1 else 0
                val isLower = if (y and side != 0) 1 else 0
                along += side * side * ((3 * isRight) xor isLower)
                if (isLower == 0) {
                    if (isRight == 1) {
                        x = CURVE_SIDE - x
                        y = CURVE_SIDE - y
                    }
                    x = y.also { y = x }
                }
                side /= 2
            }
            return along
        }
    }
}
