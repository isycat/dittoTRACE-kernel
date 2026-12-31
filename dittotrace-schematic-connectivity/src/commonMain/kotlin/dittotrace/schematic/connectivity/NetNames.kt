package dittotrace.schematic.connectivity

/**
 * Gives each net a name that no other has. Of those that would have the same name one keeps it, and the others get a number
 * after it. A net keeps its number as long as nothing takes that name, so that an edit renames as little as it can.
 */
internal class NetNames {
    private val buckets = HashMap<String, LinkedHashSet<PartGroup>>()
    private val holders = HashMap<String, PartGroup>()

    /** Names the [changed] groups, and others only where they are in the way of these. Returns those whose name or number is new. */
    fun update(gone: Collection<PartGroup>, changed: Collection<PartGroup>, formerBuckets: Map<PartGroup, String?>): Set<PartGroup> {
        val open = sorted(gone, changed, formerBuckets)
        val before = LinkedHashMap<PartGroup, Pair<String?, Int>>()
        val rest = mutableListOf<PartGroup>()
        while (open.isNotEmpty()) {
            val bucket = open.first().also { open -= it }
            val members = buckets[bucket] ?: continue
            for (group in members.filter { it !in before }) {
                before[group] = group.state.name to group.state.number
                if (group.state.name != null) remember(group, bucket)
                release(group)
            }
            val (first, others) = members.minWith(BEST_FIRST).let { best -> members.partition { it === best } }
            rest += others
            if (!takeName(first.single(), open)) rest += first
        }
        number(rest.sortedBy { it.parts[0] })
        return before.keys.filterTo(LinkedHashSet()) { before[it] != it.state.name to it.state.number }
    }

    /** Puts the groups in the buckets where they belong now, and returns those that are not as they were. */
    private fun sorted(
        gone: Collection<PartGroup>,
        changed: Collection<PartGroup>,
        formerBuckets: Map<PartGroup, String?>,
    ): LinkedHashSet<String> {
        val open = LinkedHashSet<String>()
        for (group in gone) leave(group, group.state.bucket)?.let { open += it }
        for ((group, bucket) in formerBuckets) {
            remember(group, bucket)
            leave(group, bucket)?.let { open += it }
        }
        for (group in changed) {
            val bucket = group.state.bucket ?: continue
            buckets.getOrPut(bucket) { LinkedHashSet() } += group
            open += bucket
        }
        return open
    }

    /** Gives [group] its name without a number if no other has that. One with a number makes way, and its bucket is [open] again. */
    private fun takeName(group: PartGroup, open: MutableSet<String>): Boolean {
        val name = group.state.nameWith(0)
        val other = holders[name]
        if (other != null && other.state.number == 0) return false
        other?.state?.bucket?.let { open += it }
        hold(group, 0, name)
        return true
    }

    /** Takes [group] out of [bucket] and gives back that, in which there is a name to give again now. */
    private fun leave(group: PartGroup, bucket: String?): String? {
        release(group)
        val left = bucket?.let(buckets::get)
        left?.remove(group)
        if (left?.isEmpty() == true) buckets.remove(bucket)
        return bucket
    }

    private fun number(rest: List<PartGroup>) {
        for (group in rest) {
            val earlier = group.state.earlier ?: continue
            if (earlier.number > 0 && earlier.bucket == group.state.bucket) tryNumber(group, earlier.number)
        }
        val next = HashMap<String?, Int>()
        for (group in rest) {
            if (group.state.name != null) continue
            var number = next[group.state.baseName] ?: 1
            while (!tryNumber(group, number)) number++
            next[group.state.baseName] = number
        }
    }

    private fun tryNumber(group: PartGroup, number: Int): Boolean {
        val name = group.state.nameWith(number)
        if (name in holders) return false
        hold(group, number, name)
        return true
    }

    private fun hold(group: PartGroup, number: Int, name: String) {
        holders[name] = group
        group.state.name = name
        group.state.number = number
    }

    private fun remember(group: PartGroup, bucket: String?) {
        group.state.earlier = NetState.Earlier(bucket, group.state.number, group.itemCount)
    }

    private fun release(group: PartGroup) {
        val name = group.state.name ?: return
        if (holders[name] === group) holders -= name
        group.state.name = null
    }

    private companion object {
        /** Who keeps the plain name: the better claim, or among names after pins the net that had it. */
        val BEST_FIRST = Comparator<PartGroup> { a, b ->
            val first = checkNotNull(a.state.best)
            val second = checkNotNull(b.state.best)
            var order = second.source.isStrong.compareTo(first.source.isStrong)
            if (order == 0) {
                order = if (first.source.isStrong) second.compareStrength(first) else weight(b).compareTo(weight(a))
            }
            if (order == 0) a.parts[0].compareTo(b.parts[0]) else order
        }

        private fun weight(group: PartGroup): Int =
            group.state.earlier?.let { if (it.bucket == group.state.bucket && it.number == 0) it.weight else 0 } ?: 0
    }
}
