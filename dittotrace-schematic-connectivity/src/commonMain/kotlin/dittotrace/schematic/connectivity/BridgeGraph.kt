package dittotrace.schematic.connectivity

/** The nets that symbols lead from and to. */
internal class BridgeGraph(private val nets: Nets) {
    private var neighbours = LinkedHashMap<Int, MutableList<Int>>()
    private val nextToPower = LinkedHashSet<Int>()

    /** Takes in a symbol between [a] and [b]. Through a net that gives power no signal goes. */
    fun add(a: Int, b: Int, isPowerA: Boolean, isPowerB: Boolean) {
        if (isPowerA || isPowerB) {
            if (!isPowerA) nextToPower += a
            if (!isPowerB) nextToPower += b
            return
        }
        neighbours.getOrPut(a) { mutableListOf() } += b
        neighbours.getOrPut(b) { mutableListOf() } += a
    }

    /** Leaves out nets that are no part of a signal's way, but hang on it. */
    fun leaveBranchesOut() {
        leaveOut(pulledEnds())
        leaveOut(groupsOf(neighbours.keys).flatMapTo(HashSet()) { stubsOf(it) })
    }

    private fun leaveOut(gone: Set<Int>) {
        if (gone.isEmpty()) return
        val left = LinkedHashMap<Int, MutableList<Int>>()
        for ((net, others) in neighbours) {
            if (net in gone) continue
            val rest = others.filterTo(mutableListOf()) { it !in gone }
            if (rest.isNotEmpty()) left[net] = rest
        }
        neighbours = left
    }

    /** Nets at an end that a part pulls to a power net, and those that are at an end then. A few such nets are left as they are. */
    private fun pulledEnds(): Set<Int> {
        if (neighbours.size <= FEW || nextToPower.size <= FEW) return emptySet()
        val degrees = neighbours.mapValuesTo(HashMap()) { it.value.size }
        val gone = HashSet<Int>()
        val open = ArrayDeque(nextToPower.filter { (degrees[it] ?: 2) <= 1 })
        while (open.isNotEmpty()) {
            val net = open.removeFirst()
            if (!gone.add(net)) continue
            for (other in neighbours.getValue(net)) {
                if (other in gone) continue
                val degree = degrees.getValue(other) - 1
                degrees[other] = degree
                if (degree <= 1 && other in nextToPower) open += other
            }
        }
        return gone
    }

    /** Nets of a long [group] that hang on a net where others meet, the first by name, until the group is not long any more. */
    private fun stubsOf(group: Set<Int>): List<Int> {
        if (group.size <= LONG) return emptyList()
        val stubs = group.filter { net -> neighbours.getValue(net).singleOrNull()?.let { neighbours.getValue(it).size > 2 } == true }
        val byName = compareBy<Int> { nets[it].name.lowercase() }.thenBy { nets[it].name }
        return stubs.sortedWith(byName).take(group.size - LONG)
    }

    /** The nets that hang together, by the first of their names. */
    fun groups(): List<Set<Int>> = groupsOf(neighbours.keys.sortedWith { a, b -> compareNames(nets[a].name, nets[b].name) })

    private fun groupsOf(starts: Collection<Int>): List<Set<Int>> {
        val seen = HashSet<Int>()
        return starts.mapNotNull { start ->
            if (!seen.add(start)) return@mapNotNull null
            val group = linkedSetOf(start)
            val open = ArrayDeque(group)
            while (open.isNotEmpty()) {
                for (other in neighbours.getValue(open.removeFirst())) {
                    if (seen.add(other)) {
                        open +=
                            other.also(group::add)
                    }
                }
            }
            group
        }
    }

    private companion object {
        const val FEW = 2
        const val LONG = 4
    }
}
