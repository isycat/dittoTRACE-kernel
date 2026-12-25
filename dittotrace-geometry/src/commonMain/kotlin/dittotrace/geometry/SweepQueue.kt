package dittotrace.geometry

/** Levels still to come, each with an edge and a note on it, largest first. */
internal class SweepQueue {
    private var heap = LongArray(FIRST_ROOM)
    private var size = 0

    fun isEmpty(): Boolean = size == 0
    fun firstLevel(): Int = (heap[0] shr Int.SIZE_BITS).toInt()
    fun firstEdge(): Int = heap[0].toInt()

    fun add(level: Int, edge: Int) {
        if (size == heap.size) heap = heap.copyOf(size * 2)
        val items = heap
        val key = (level.toLong() shl Int.SIZE_BITS) or edge.toLong()
        var i = size++
        while (i > 0) {
            val parent = (i - 1) shr 1
            val above = items[parent]
            if (above >= key) break
            items[i] = above
            i = parent
        }
        items[i] = key
    }

    fun removeFirst() {
        val items = heap
        val last = items[--size]
        var i = 0
        while (true) {
            var child = 2 * i + 1
            if (child >= size) break
            var largest = items[child]
            if (child + 1 < size && items[child + 1] > largest) largest = items[++child]
            if (largest <= last) break
            items[i] = largest
            i = child
        }
        items[i] = last
    }

    private companion object {
        const val FIRST_ROOM = 64
    }
}
