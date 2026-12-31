package dittotrace.geometry

/** Things numbered from 0 that are joined in groups. */
class JoinedSets(size: Int) {
    private val parents = IntArray(size) { it }
    private val sizes = IntArray(size) { 1 }

    /** How many groups there are. */
    var groupCount: Int = size
        private set

    /** The thing that stands for the group [item] is in. */
    fun find(item: Int): Int {
        var root = item
        while (parents[root] != root) {
            parents[root] = parents[parents[root]]
            root = parents[root]
        }
        return root
    }

    fun isJoined(a: Int, b: Int): Boolean = find(a) == find(b)

    /** Joins the groups of [a] and [b], and tells whether they were apart. */
    fun join(a: Int, b: Int): Boolean {
        val first = find(a)
        val second = find(b)
        if (first == second) return false
        val (large, small) = if (sizes[first] >= sizes[second]) first to second else second to first
        parents[small] = large
        sizes[large] += sizes[small]
        groupCount--
        return true
    }

    /**
     * Joins as many groups as [edges] can with the least weight, and calls [action] with each edge that did, the lightest
     * first. Of edges with the same weight the one between the lower numbers comes first.
     */
    fun joinByLeast(edges: WeightedEdges, action: (from: Int, to: Int) -> Unit) {
        val order = IntArray(edges.size) { it }
        joinPart(edges, order, 0, order.size, action)
    }

    /** Edges whose ends are joined by lighter ones are dropped before anything sorts them. */
    private fun joinPart(edges: WeightedEdges, order: IntArray, from: Int, to: Int, action: (Int, Int) -> Unit) {
        if (from >= to || groupCount == 1) return
        if (to - from <= SORTED_SIZE) {
            edges.sort(order, from, to)
            for (i in from until to) {
                val edge = order[i]
                if (join(edges.from(edge), edges.to(edge))) action(edges.from(edge), edges.to(edge))
            }
            return
        }
        val middle = edges.split(order, from, to)
        joinPart(edges, order, from, middle, action)
        if (groupCount == 1) return
        var end = middle
        for (i in middle until to) {
            val edge = order[i]
            if (!isJoined(edges.from(edge), edges.to(edge))) order[end++] = edge
        }
        joinPart(edges, order, middle, end, action)
    }

    private companion object {
        const val SORTED_SIZE = 1024
    }
}

/** Edges between numbered things, each with a weight. */
class WeightedEdges(capacity: Int = 16) {
    private var ends = LongArray(capacity)
    private var weights = LongArray(capacity)

    var size: Int = 0
        private set

    fun add(a: Int, b: Int, weight: Long) {
        if (size == ends.size) {
            ends = ends.copyOf(size * 2 + 1)
            weights = weights.copyOf(size * 2 + 1)
        }
        ends[size] = minOf(a, b).toLong() shl Int.SIZE_BITS or maxOf(a, b).toLong()
        weights[size++] = weight
    }

    internal fun from(edge: Int): Int = (ends[edge] shr Int.SIZE_BITS).toInt()
    internal fun to(edge: Int): Int = ends[edge].toInt()

    private fun compare(a: Int, b: Int): Int {
        val byWeight = weights[a].compareTo(weights[b])
        return if (byWeight != 0) byWeight else ends[a].compareTo(ends[b])
    }

    internal fun sort(order: IntArray, from: Int, to: Int) {
        val sorted = order.slice(from until to).sortedWith(::compare)
        for (i in sorted.indices) order[from + i] = sorted[i]
    }

    /** Moves the lighter half of a part of [order] before the heavier, and tells where that begins. */
    internal fun split(order: IntArray, from: Int, to: Int): Int {
        val middle = (from + to) ushr 1
        var low = from
        var high = to - 1
        while (low < high) {
            val pivot = medianOf(order[low], order[(low + high) ushr 1], order[high])
            var i = low
            var k = high
            while (i <= k) {
                while (compare(order[i], pivot) < 0) i++
                while (compare(order[k], pivot) > 0) k--
                if (i <= k) order[i] = order[k].also { order[k--] = order[i++] }
            }
            when {
                middle <= k -> high = k
                middle >= i -> low = i
                else -> return middle
            }
        }
        return middle
    }

    private fun medianOf(a: Int, b: Int, c: Int): Int {
        val (low, high) = if (compare(a, b) <= 0) a to b else b to a
        return when {
            compare(c, low) <= 0 -> low
            compare(c, high) >= 0 -> high
            else -> c
        }
    }
}
