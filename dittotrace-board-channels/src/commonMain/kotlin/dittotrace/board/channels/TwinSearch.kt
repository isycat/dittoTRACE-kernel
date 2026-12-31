package dittotrace.board.channels

import dittotrace.board.Nets
import dittotrace.geometry.Polyline
import dittotrace.model.Uuid

/** Looks for footprints that are wired like [parts]. */
internal class TwinSearch(private val on: ChannelBoard, private val parts: Set<Int>, private val allowsMissing: Boolean) {
    /** The nets that belong to the parts, which those of a twin have to match. */
    private val nets = Channel(on, parts, Polyline()).ownNets()

    /** The parts that no more than one of the nets joins to the others. */
    private val leaves = parts.filterTo(HashSet()) { on.nets(it).count(nets::contains) <= 1 }

    fun candidates(): List<ChannelCandidate> = onOtherSheets().ifEmpty(::anywhere)

    /** The candidate with [pairs], or null where it lacks more than it may. */
    private fun candidate(pairs: Map<Int, Int>): ChannelCandidate? {
        val missing = parts - pairs.keys
        return if (missing.isEmpty() || (allowsMissing && leaves.containsAll(missing))) ChannelCandidate(pairs, missing) else null
    }

    /** The parts with the same symbols on other sheets that are read from the same file. */
    private fun onOtherSheets(): List<ChannelCandidate> {
        fun steps(handle: Int) = on.footprint(handle).origin.path.steps
        val sheet = parts.map { steps(it).dropLast(1) }.reduce { a, b -> a.zip(b).takeWhile { (x, y) -> x == y }.map { it.first } }
        if (sheet.isEmpty()) return emptyList()
        val byEnd = parts.associateBy { steps(it).drop(sheet.size) }
        val found = LinkedHashMap<List<Uuid>, HashMap<Int, Int>>()
        for (handle in on.footprints) {
            val path = steps(handle)
            val other = path.take(sheet.size)
            val own = byEnd[path.drop(sheet.size)].takeIf { handle !in parts && other != sheet } ?: continue
            if (path.size > sheet.size &&
                on.footprint(own).source == on.footprint(handle).source
            ) {
                found.getOrPut(other) { HashMap() }[own] = handle
            }
        }
        return found.values.mapNotNull(::candidate)
    }

    private fun anywhere(): List<ChannelCandidate> {
        fun twins(handle: Int) = on.twins.getValue(on.footprint(handle).source)
        val seed = parts.minWith(compareBy({ it in leaves }, { twins(it).size }, { it }))
        val order = outwardsFrom(seed)
        val claimed = HashSet(parts)
        val found = ArrayList<ChannelCandidate>()
        for (twin in twins(seed)) {
            if (twin in claimed) continue
            val walk = Walk(order, claimed)
            val isFound = walk.pair(0, twin)
            if (walk.isOver) found += ChannelCandidate(mapOf(seed to twin), parts - seed, isUndecided = true)
            val candidate = (if (isFound && !walk.isOver) candidate(walk.pairs.toMap()) else null) ?: continue
            if (isSame(candidate.pairs)) {
                claimed += candidate.pairs.values
                found += candidate
            }
        }
        return found
    }

    private fun outwardsFrom(seed: Int): List<Int> {
        val order = LinkedHashSet<Int>()
        val next = ArrayDeque(listOf(seed))
        while (next.isNotEmpty()) {
            val part = next.removeFirst()
            if (!order.add(part)) continue
            for (net in on.nets(part)) if (net in nets) next += on.owners.getValue(net).filter { it in parts && it !in order }
        }
        return order.toList()
    }

    /** Whether the pairs agree in all of their wiring, but for the nets that go to more than one footprint besides them. */
    private fun isSame(pairs: Map<Int, Int>): Boolean {
        val all = pairs.keys + pairs.values
        val supplies = on.nets(all).filterNotTo(HashSet()) { on.isOwnNet(it, all) }
        val reference = Channel(on, pairs.keys, Polyline())
        val target = Channel(on, pairs.values.toSet(), Polyline())
        return match(reference, target, supplies) is ChannelMatch.Same
    }

    /** Goes along the nets of the parts and of a twin at once and pairs up what is on them. */
    private inner class Walk(private val order: List<Int>, private val claimed: Set<Int>) {
        val pairs = LinkedHashMap<Int, Int>()
        private val used = HashSet<Int>()
        private val netOf = HashMap<Int, Int>()
        private val netsUsed = HashSet<Int>()
        private var stepsLeft = MOST_STEPS

        val isOver: Boolean get() = stepsLeft < 0

        fun pair(index: Int, twin: Int): Boolean {
            val part = order[index]
            val bound = ArrayList<Int>()
            if (bind(part, twin, bound)) {
                pairs[part] = twin
                used += twin
                if (goOn(index + 1)) return true
                pairs -= part
                used -= twin
            }
            for (net in bound) netOf.remove(net)?.let(netsUsed::remove)
            return false
        }

        private fun bind(part: Int, twin: Int, bound: MutableList<Int>): Boolean {
            val its = on.footprint(twin).pads
            for (pad in on.footprint(part).pads) {
                if (pad.net !in nets) continue
                val net = its.find { it.number == pad.number }?.net ?: return false
                val known = netOf[pad.net]
                if (known == net) continue
                if (known != null || net == Nets.NONE || !netsUsed.add(net)) return false
                netOf[pad.net] = net
                bound += pad.net
            }
            return true
        }

        private fun goOn(index: Int): Boolean {
            if (index == order.size) return true
            if (--stepsLeft < 0) return false
            val part = order[index]
            val source = on.footprint(part).source
            val net = on.footprint(part).pads.firstNotNullOfOrNull { netOf[it.net] }
            for (twin in net?.let(on.owners::get).orEmpty()) {
                val isFree = twin !in claimed && twin !in used
                if (isFree && on.footprint(twin).source == source && pair(index, twin)) return true
                if (isOver) return false
            }
            return allowsMissing && part in leaves && goOn(index + 1)
        }
    }

    private companion object {
        const val MOST_STEPS = 10_000
    }
}
