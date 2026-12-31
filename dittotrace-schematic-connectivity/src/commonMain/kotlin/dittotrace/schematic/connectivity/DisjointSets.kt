package dittotrace.schematic.connectivity

/** Sets that only ever join. */
internal class DisjointSets(size: Int) {
    private val parents = IntArray(size) { it }
    private val sizes = IntArray(size) { 1 }

    fun find(item: Int): Int {
        var at = item
        while (parents[at] != at) {
            parents[at] = parents[parents[at]]
            at = parents[at]
        }
        return at
    }

    fun join(a: Int, b: Int) {
        val first = find(a)
        val second = find(b)
        if (first == second) return
        val (larger, smaller) = if (sizes[first] >= sizes[second]) first to second else second to first
        parents[smaller] = larger
        sizes[larger] += sizes[smaller]
    }
}
