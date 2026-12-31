package dittotrace.drawing.format

/**
 * The order of what is in a file. It is that of [order], but where that leaves two alike, what a file [says] of the items does,
 * so that the ids that a program gave change nothing. Items of which a file says the same stay in the order they had.
 */
class FileOrder<T>(private val order: Comparator<in T>, private val says: (T) -> ByteArray) {
    fun sorted(items: List<T>): List<T> = if (items.size < 2) items else indices(items).map(items::get)

    /** The places of the [items] in their list, in order. */
    fun indices(items: List<T>): List<Int> {
        val sorted = items.indices.sortedWith(compareBy(order) { items[it] })
        val places = ArrayList<Int>(sorted.size)
        var start = 0
        for (end in 1..sorted.size) {
            if (end < sorted.size && order.compare(items[sorted[start]], items[sorted[end]]) == 0) continue
            val alike = sorted.subList(start, end)
            places += if (alike.size == 1) alike else alike.map { it to says(items[it]) }.sortedWith(BY_BYTES).map { it.first }
            start = end
        }
        return places
    }

    private companion object {
        val BY_BYTES = Comparator<Pair<Int, ByteArray>> { (_, a), (_, b) -> compareBytes(a, b) }

        fun compareBytes(a: ByteArray, b: ByteArray): Int {
            for (i in 0 until minOf(a.size, b.size)) if (a[i] != b[i]) return a[i].compareTo(b[i])
            return a.size.compareTo(b.size)
        }
    }
}
