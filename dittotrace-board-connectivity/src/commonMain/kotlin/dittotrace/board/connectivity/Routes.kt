package dittotrace.board.connectivity

import dittotrace.board.length
import dittotrace.maths.roundedToLong

/** The ways between two pads over copper of their net. */
class Route(val nodes: List<Node>) {
    /** The length of the tracks. */
    val length: Long get() = nodes.sumOf(::lengthOf)
}

private fun lengthOf(node: Node): Long = if (node is Node.TrackNode) node.track.length.roundedToLong() else 0L

private class Reached(val node: Node, val shapes: Int, val length: Long, val before: Reached?) : Comparable<Reached> {
    override fun compareTo(other: Reached): Int = compareValuesBy(this, other, { it.shapes }, { it.length }, { it.node })

    fun toRoute() = Route(generateSequence(this) { it.before }.map { it.node }.toList().reversed())

    /** Whether to come to the node this way beats the [known] one. Of two that are as good the one over the lower node does. */
    fun isBetterThan(known: Reached?): Boolean {
        val order = compareTo(known ?: return true)
        return order < 0 || (order == 0 && checkNotNull(before).node < checkNotNull(known.before).node)
    }
}

/** The route from one node to another with the fewest shapes, and of those the shortest. No zone is on it. */
fun Connectivity.route(from: Node, to: Node): Route? {
    val best = HashMap<Node, Reached>()
    val settled = HashSet<Node>()
    val open = ReachedQueue()
    Reached(from, 0, 0L, null).also {
        best[from] = it
        open.add(it)
    }
    while (true) {
        val reached = open.removeFirst() ?: return null
        if (!settled.add(reached.node)) continue
        if (reached.node === to || reached.node.compareTo(to) == 0) return reached.toRoute()
        for (next in neighbours(reached.node).filter { it !in settled && it !is Node.Island && it.net == from.net }) {
            val step = Reached(next, reached.shapes + if (next is Node.ShapeNode) 1 else 0, reached.length + lengthOf(next), reached)
            if (step.isBetterThan(best[next])) {
                best[next] = step
                open.add(step)
            }
        }
    }
}

/** A heap with the least at its top. */
private class ReachedQueue {
    private val items = ArrayList<Reached>()

    fun add(item: Reached) {
        items += item
        var i = items.lastIndex
        while (i > 0) {
            val above = (i - 1) / 2
            if (items[above] <= item) break
            items[i] = items[above]
            i = above
        }
        items[i] = item
    }

    fun removeFirst(): Reached? {
        val first = items.firstOrNull() ?: return null
        val last = items.removeAt(items.lastIndex)
        if (items.isEmpty()) return first
        var i = 0
        while (true) {
            var below = 2 * i + 1
            if (below >= items.size) break
            if (below + 1 < items.size && items[below + 1] < items[below]) below++
            if (last <= items[below]) break
            items[i] = items[below]
            i = below
        }
        items[i] = last
        return first
    }
}
