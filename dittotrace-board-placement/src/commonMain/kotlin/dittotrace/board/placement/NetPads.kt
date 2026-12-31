package dittotrace.board.placement

import dittotrace.geometry.Point

/** Where the pads of one net are that others on it can be joined to, found by how near they are. */
internal class NetPads(pads: List<Point>) {
    private val order = pads.indices.sortedBy { pads[it].x }.toIntArray()
    private val places = LongArray(pads.size) { pads[order[it]].packed }

    /** The pad nearest to [p], of those equally near the first; null where there is none. */
    fun nearest(p: Point): Point? {
        val middle = firstFrom(p.x)
        var least = Long.MAX_VALUE
        var best = -1

        /** Whether pads further on in this direction can be nearer. */
        fun offer(i: Int): Boolean {
            val at = Point(places[i])
            val across = at.x.toLong() - p.x
            if (across * across > least) return false
            val distance = (at - p).squaredLength
            if (distance < least || (distance == least && order[i] < order[best])) {
                least = distance
                best = i
            }
            return true
        }

        var i = middle
        while (i < places.size && offer(i)) i++
        i = middle - 1
        while (i >= 0 && offer(i)) i--
        return if (best < 0) null else Point(places[best])
    }

    private fun firstFrom(x: Int): Int {
        var low = 0
        var high = places.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (Point(places[middle]).x < x) low = middle + 1 else high = middle
        }
        return low
    }
}
