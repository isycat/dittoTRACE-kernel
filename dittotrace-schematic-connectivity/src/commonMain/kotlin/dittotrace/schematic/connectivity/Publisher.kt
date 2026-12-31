package dittotrace.schematic.connectivity

import dittotrace.model.Table
import dittotrace.model.UuidPath

/** Makes the nets that others see from the groups that an update formed, and says how they came from those there were. */
internal class Publisher(
    private val old: Nets,
    private val removed: Collection<Part>,
    private val dissolved: List<PartGroup>,
    private val formed: List<PartGroup>,
) {
    private val overlaps = HashMap<PartGroup, Map<PartGroup, Int>>()

    /** The sheets on which some net is another than it was. */
    val changedSheets: MutableSet<UuidPath> = HashSet()

    var changes: NetChanges = NetChanges()
        private set

    /** Finds for each group the one of the groups before that it has most of. */
    fun continueNets() {
        val items = HashMap<PlacedId, PartGroup?>()
        for (part in removed) part.subnet?.ids?.associateWithTo(items) { part.group }
        val slots = removed.filter { it.slot != null }.associate { it.slot?.id to it.group }
        fun origins(part: Part): List<Pair<PartGroup?, Int>> {
            val before = part.before
            return when {
                before != null -> listOf(before to (part.subnet?.members?.size ?: 1))
                part.subnet != null -> part.subnet.ids.map { items[it] to 1 }
                else -> listOf(slots[part.slot?.id] to 1)
            }
        }
        for (group in formed) {
            val weights = LinkedHashMap<PartGroup, Int>()
            for ((from, weight) in group.parts.flatMap(::origins)) {
                if (from != null && from.state.isBus == group.state.isBus) weights[from] = (weights[from] ?: 0) + weight
            }
            overlaps[group] = weights
            val from = mostOf(weights) ?: continue
            group.state.earlier = NetState.Earlier(from.state.bucket, from.state.number, weights.getValue(from))
        }
    }

    private fun mostOf(weights: Map<PartGroup, Int>): PartGroup? = weights.keys.maxWithOrNull { a, b ->
        weights.getValue(a).compareTo(weights.getValue(b)).let { if (it != 0) it else b.parts[0].compareTo(a.parts[0]) }
    }

    /** The table of all nets, with the new ones and those [renamed] put into it. */
    fun publish(renamed: Collection<PartGroup>): Table<Net> {
        if (formed.isEmpty() && dissolved.isEmpty() && renamed.isEmpty()) return old.all
        val editor = old.all.edit()
        val kept = assignIds()
        val removedIds = dissolved.filter { it !in kept }.mapTo(HashSet()) { it.state.id }
        for (id in removedIds) editor.remove(id)
        for (group in formed) if (group.state.id < 0) group.state.id = editor.add(PLACEHOLDER)
        val stale = formed.flatMapTo(LinkedHashSet()) { it.withBusesAndMembers() }
        stale += renamed
        for (group in stale) editor[group.state.id] = netOf(group)
        for (group in formed) {
            group.parts.filter { it.before?.state?.id != group.state.id }.mapNotNullTo(changedSheets) { it.subnet?.place?.path }
        }
        changes = describe(renamed, stale.mapTo(HashSet()) { it.state.id }, removedIds)
        return editor.table()
    }

    private fun PartGroup.withBusesAndMembers() = listOf(this) + parts.mapNotNull { it.bus } + state.slots.map { checkNotNull(it.group) }

    /** Gives each group the id of the one it goes on from, or of two such groups the one that has more of it. */
    private fun assignIds(): Set<PartGroup> {
        val heirs = LinkedHashMap<PartGroup, PartGroup>()
        for (group in formed.sortedBy { it.parts[0] }) {
            val weights = overlaps[group].orEmpty()
            val from = mostOf(weights) ?: continue
            val other = heirs[from]
            if (other == null || weights.getValue(from) > (overlaps.getValue(other)[from] ?: 0)) heirs[from] = group
        }
        for ((from, group) in heirs) group.state.id = from.state.id
        return heirs.keys
    }

    private fun netOf(group: PartGroup): Net {
        val state = group.state
        val members = state.slots.map { checkNotNull(it.group).state.id }
        return Net(
            state.id,
            NameParts(state.name.orEmpty(), state.baseName.orEmpty(), state.number, state.nameSlot?.slot?.nameInBus),
            state.best,
            group.parts.mapNotNull { it.subnet },
            state.netClasses,
            NetInBuses(
                state.isBus,
                members.take(state.memberCount),
                group.parts.mapNotNull { it.bus?.state?.id }.distinct(),
                members.drop(state.memberCount),
                group.parts.mapNotNull { it.slot?.let(::wayOf) },
            ),
        )
    }

    private fun wayOf(slot: BusSlot) =
        BusWay(slot.claim, slot.keys.filter { it.scope == NetKey.Scope.SHEET }.map { checkNotNull(it.place) to it.name })

    private fun describe(renamed: Collection<PartGroup>, changed: Set<Int>, removedIds: Set<Int>): NetChanges {
        val number = HashMap<PartGroup, Int>()
        for (group in dissolved + formed) number[group] = number.size
        val sets = DisjointSets(number.size)
        for ((group, weights) in overlaps) for (from in weights.keys) sets.join(number.getValue(group), number.getValue(from))
        val before = dissolved.groupBy { sets.find(number.getValue(it)) }
        val after = formed.groupBy { sets.find(number.getValue(it)) }
        val added = mutableListOf<String>()
        val gone = mutableListOf<String>()
        val names = HashMap<String, String>()
        val merged = mutableListOf<Pair<List<String>, String>>()
        val split = mutableListOf<Pair<String, List<String>>>()
        for (key in before.keys + after.keys) {
            val from = before[key].orEmpty().map { old.all[it.state.id].name }.filter { it.isNotEmpty() }.sorted()
            val to = after[key].orEmpty().mapNotNull { it.state.name }.sorted()
            when {
                from.size == 1 && to.size == 1 -> if (from[0] != to[0]) names[from[0]] = to[0]
                from.size > 1 && to.size == 1 -> merged += from to to[0]
                from.size == 1 && to.size > 1 -> split += from[0] to to
                else -> {
                    gone += from
                    added += to
                }
            }
        }
        for (group in renamed) {
            if (group in number) continue
            val from = old.all[group.state.id].name
            if (from != group.state.name) names[from] = group.state.name.orEmpty()
        }
        return NetChanges(
            added.sorted(),
            gone.sorted(),
            names,
            merged.sortedBy {
                it.second
            },
            split.sortedBy { it.first },
            changed,
            removedIds,
        )
    }

    private companion object {
        val PLACEHOLDER = Net(-1, NameParts(), null, emptyList(), emptyList(), NetInBuses())
    }
}
