package dittotrace.geometry

import kotlin.jvm.JvmField

/**
 * Boxes found by where they are, each with the number of what is in it. A tree never changes: [with] and [without] give a
 * new one that shares all but a few nodes with this one, so that a snapshot costs nothing to keep.
 */
class BoxTree private constructor(@PublishedApi internal val root: Node?, val size: Int) {
    val isEmpty: Boolean get() = size == 0
    val height: Int get() = root?.height ?: 0
    val box: Box get() = root?.box ?: Box.EMPTY

    /** Calls [action] for everything whose box touches [box], until it gives false. Whether it never did. */
    inline fun all(box: Box, action: (Int) -> Boolean): Boolean {
        var stack = arrayOfNulls<Node>(FIRST_ROOM)
        var depth = 0
        if (root != null) stack[depth++] = root
        while (depth > 0) {
            val node = stack[--depth]!!
            for (i in node.count - 1 downTo 0) {
                if (!node.meets(i, box)) continue
                val children = node.children
                if (children == null && !action(node.ids[i])) return false
                if (depth == stack.size) stack = stack.copyOf(2 * depth)
                if (children != null) stack[depth++] = children[i]
            }
        }
        return true
    }

    inline fun any(box: Box, action: (Int) -> Boolean): Boolean = !all(box) { !action(it) }

    inline fun forEach(box: Box, action: (Int) -> Unit) {
        all(box) {
            action(it)
            true
        }
    }

    inline fun forEach(action: (Int) -> Unit) = forEach(EVERYWHERE, action)

    /** The [count] things nearest to [p], the nearest first. */
    fun nearest(p: Point, count: Int): List<Int> {
        val around = Box(p.x, p.y, p.x, p.y)
        val waiting = NearestQueue()
        if (root != null) waiting.add(0L, root, 0)
        val found = mutableListOf<Int>()
        while (found.size < count && waiting.isNotEmpty) {
            val (node, id) = waiting.removeNearest()
            if (node == null) {
                found.add(id)
                continue
            }
            for (i in 0 until node.count) {
                val distance = node.boxAt(i).squaredDistanceTo(around)
                if (node.children == null) waiting.add(distance, null, node.ids[i]) else waiting.add(distance, node.children[i], 0)
            }
        }
        return found
    }

    fun with(id: Int, box: Box): BoxTree {
        if (root == null) return BoxTree(Node.leaf(box, id), 1)
        val grown = root.with(id, box)
        return BoxTree(if (grown.size == 1) grown[0] else Node.over(grown), size + 1)
    }

    /** This tree without [id]. It is looked for in [box] first, and everywhere if it is not there. */
    fun without(id: Int, box: Box): BoxTree {
        if (root == null) return this
        val orphans = mutableListOf<Node>()
        val rest = root.without(id, box, orphans) ?: root.without(id, EVERYWHERE, orphans) ?: return this
        var top = rest
        while (top.children != null && top.count == 1) top = top.children[0]
        var tree = BoxTree(top.takeIf { it.count > 0 }, size - 1)
        for (orphan in orphans) {
            orphan.forEachLeaf { leaf ->
                for (i in 0 until leaf.count) tree = BoxTree(tree.with(leaf.ids[i], leaf.boxAt(i)).root, size - 1)
            }
        }
        return tree
    }

    /** Up to [ROOM] boxes, over [children] or, in a leaf, for [ids]. */
    @PublishedApi
    internal class Node(@JvmField val bounds: IntArray, @JvmField val children: Array<Node>?, @JvmField val ids: IntArray) {
        val count: Int get() = bounds.size / SIDES
        val height: Int get() = 1 + (children?.get(0)?.height ?: 0)
        val box: Box get() = (1 until count).fold(boxAt(0)) { all, i -> all.merged(boxAt(i)) }

        fun boxAt(i: Int) = Box(bounds[SIDES * i], bounds[SIDES * i + 1], bounds[SIDES * i + 2], bounds[SIDES * i + BOTTOM])

        fun meets(i: Int, box: Box): Boolean = bounds[SIDES * i] <= box.right && bounds[SIDES * i + 1] <= box.bottom &&
            bounds[SIDES * i + 2] >= box.left && bounds[SIDES * i + BOTTOM] >= box.top

        fun forEachLeaf(action: (Node) -> Unit) {
            if (children == null) action(this) else children.forEach { it.forEachLeaf(action) }
        }

        /** This node with one more box under it, in two parts where it became too full. */
        fun with(id: Int, box: Box): List<Node> {
            if (children == null) return Node(bounds + sidesOf(box), null, ids + id).inRoom()
            val place = placeFor(box)
            val grown = children[place].with(id, box)
            return replaced(place, grown).inRoom()
        }

        /** This node without [id], or null where it is not under it. Nodes left nearly empty go to [orphans]. */
        fun without(id: Int, box: Box, orphans: MutableList<Node>): Node? {
            if (children == null) {
                val place = (0 until count).firstOrNull { ids[it] == id && meets(it, box) } ?: return null
                return Node(bounds.withoutRange(SIDES * place, SIDES), null, ids.withoutRange(place, 1))
            }
            for (i in 0 until count) {
                val rest = (if (meets(i, box)) children[i].without(id, box, orphans) else null) ?: continue
                val isKept = rest.count >= LEAST || (count == 1 && rest.count > 0)
                if (!isKept && rest.count > 0) orphans.add(rest)
                return replaced(i, if (isKept) listOf(rest) else emptyList())
            }
            return null
        }

        private fun replaced(i: Int, nodes: List<Node>): Node {
            val before = children!!
            val after = Array(before.size - 1 + nodes.size) { k ->
                when {
                    k < i -> before[k]
                    k - i < nodes.size -> nodes[k - i]
                    else -> before[k + 1 - nodes.size]
                }
            }
            val sides = IntArray(SIDES * after.size)
            bounds.copyInto(sides, 0, 0, SIDES * i)
            nodes.forEachIndexed { k, node -> sidesOf(node.box).copyInto(sides, SIDES * (i + k)) }
            bounds.copyInto(sides, SIDES * (i + nodes.size), SIDES * (i + 1))
            return Node(sides, after, NO_IDS)
        }

        /** The child that grows least by [box], and of equal ones the smallest. */
        private fun placeFor(box: Box): Int {
            var best = 0
            var leastGrowth = Double.POSITIVE_INFINITY
            var leastArea = Double.POSITIVE_INFINITY
            for (i in 0 until count) {
                val width = bounds[SIDES * i + 2].toDouble() - bounds[SIDES * i]
                val height = bounds[SIDES * i + BOTTOM].toDouble() - bounds[SIDES * i + 1]
                val grownWidth = maxOf(bounds[SIDES * i + 2], box.right).toDouble() - minOf(bounds[SIDES * i], box.left)
                val grownHeight = maxOf(bounds[SIDES * i + BOTTOM], box.bottom).toDouble() - minOf(bounds[SIDES * i + 1], box.top)
                // The sides are counted too, so that boxes without an area are told apart.
                val area = width * height + width + height
                val growth = grownWidth * grownHeight + grownWidth + grownHeight - area
                if (growth < leastGrowth || (growth == leastGrowth && area < leastArea)) {
                    best = i
                    leastGrowth = growth
                    leastArea = area
                }
            }
            return best
        }

        private fun inRoom(): List<Node> {
            if (count <= ROOM) return listOf(this)
            val split = listOf(0, 1).map { axis -> bestSplit(axis) }.minBy { it.cost }
            return listOf(split.order.copyOfRange(0, split.at), split.order.copyOfRange(split.at, count)).map { part(it) }
        }

        private fun part(order: IntArray) = Node(
            IntArray(SIDES * order.size) { bounds[SIDES * order[it / SIDES] + it % SIDES] },
            children?.let { from -> Array(order.size) { from[order[it]] } },
            if (children == null) IntArray(order.size) { ids[order[it]] } else NO_IDS,
        )

        /** Where to part the boxes in their order along an axis, so that the parts overlap and reach as little as can be. */
        private fun bestSplit(axis: Int): Split {
            val order = (0 until count).sortedBy { bounds[SIDES * it + axis].toLong() + bounds[SIDES * it + axis + 2] }
            val before = order.map { boxAt(it) }.runningReduce(Box::merged)
            val after = order.asReversed().map { boxAt(it) }.runningReduce(Box::merged).asReversed()
            val at = (LEAST..count - LEAST).minBy { splitCost(before[it - 1], after[it]) }
            return Split(order.toIntArray(), at, splitCost(before[at - 1], after[at]))
        }

        private fun splitCost(a: Box, b: Box): Double {
            val shared = a.intersection(b)
            val overlap = if (shared.isEmpty) 0.0 else shared.width.toDouble() * shared.height
            return OVERLAP_WEIGHT * overlap + areaOf(a) + areaOf(b)
        }

        private fun areaOf(box: Box) = box.width.toDouble() * box.height + box.width + box.height

        companion object {
            private val NO_IDS = IntArray(0)
            private const val OVERLAP_WEIGHT = 4.0

            fun leaf(box: Box, id: Int) = Node(sidesOf(box), null, intArrayOf(id))

            fun over(nodes: List<Node>): Node {
                val sides = IntArray(SIDES * nodes.size)
                nodes.forEachIndexed { i, node -> sidesOf(node.box).copyInto(sides, SIDES * i) }
                return Node(sides, nodes.toTypedArray(), NO_IDS)
            }

            fun leaf(index: BoxIndex, from: Int, to: Int): Node = Node(
                IntArray(SIDES * (to - from)) { index.bounds[SIDES * from + it] },
                null,
                IntArray(to - from) { index.ids[from + it] },
            )
        }
    }

    private class Split(val order: IntArray, val at: Int, val cost: Double)

    companion object {
        /** The most boxes in a node, and the fewest it is left with. */
        private const val ROOM = 16
        private const val LEAST = 5
        private const val SIDES = 4
        private const val BOTTOM = 3

        @PublishedApi
        internal const val FIRST_ROOM: Int = 64

        @PublishedApi
        internal val EVERYWHERE: Box = Box(Int.MIN_VALUE, Int.MIN_VALUE, Int.MAX_VALUE, Int.MAX_VALUE)

        val EMPTY: BoxTree = BoxTree(null, 0)

        /** The tree of all [boxes] at once, which is faster and better than one by one. They are numbered from 0, or by [ids]. */
        fun of(boxes: List<Box>, ids: IntArray? = null): BoxTree {
            if (boxes.isEmpty()) return EMPTY
            val index = BoxIndex.of(boxes)
            var level = (0 until boxes.size step ROOM).map { from ->
                val leaf = Node.leaf(index, from, minOf(from + ROOM, boxes.size))
                if (ids == null) leaf else Node(leaf.bounds, null, IntArray(leaf.count) { ids[leaf.ids[it]] })
            }
            while (level.size > 1) level = level.chunked(ROOM) { Node.over(it) }
            return BoxTree(level.single(), boxes.size)
        }

        private fun sidesOf(box: Box) = intArrayOf(box.left, box.top, box.right, box.bottom)

        private fun IntArray.withoutRange(from: Int, count: Int): IntArray {
            val rest = IntArray(size - count)
            copyInto(rest, 0, 0, from)
            copyInto(rest, from, from + count)
            return rest
        }
    }
}

/** Nodes and things by their distance, in a binary heap. */
private class NearestQueue {
    private class Entry(val distance: Long, val node: BoxTree.Node?, val id: Int)

    private val heap = mutableListOf<Entry>()
    val isNotEmpty: Boolean get() = heap.isNotEmpty()

    fun add(distance: Long, node: BoxTree.Node?, id: Int) {
        heap.add(Entry(distance, node, id))
        var i = heap.lastIndex
        while (i > 0 && heap[i].distance < heap[(i - 1) / 2].distance) {
            swap(i, (i - 1) / 2)
            i = (i - 1) / 2
        }
    }

    fun removeNearest(): Pair<BoxTree.Node?, Int> {
        swap(0, heap.lastIndex)
        val nearest = heap.removeAt(heap.lastIndex)
        var i = 0
        while (true) {
            val left = 2 * i + 1
            if (left > heap.lastIndex) break
            val child = if (left < heap.lastIndex && heap[left + 1].distance < heap[left].distance) left + 1 else left
            if (heap[i].distance <= heap[child].distance) break
            swap(i, child)
            i = child
        }
        return nearest.node to nearest.id
    }

    private fun swap(i: Int, k: Int) {
        val held = heap[i]
        heap[i] = heap[k]
        heap[k] = held
    }
}
