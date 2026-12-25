package dittotrace.schematic.connectivity

/** What tells a net in a bus from others: the item whose name declares it, and its place in that name. */
internal data class SlotId(val item: PlacedId, val index: Int) : Comparable<SlotId> {
    override fun compareTo(other: SlotId): Int = item.compareTo(other.item).let { if (it != 0) it else index.compareTo(other.index) }
}

/** A net as it runs through a bus. */
internal class BusSlot(
    val id: SlotId,
    val claim: Claim,

    /** The net's name without its sheet and without that of the bus. */
    val nameInBus: String,
    val keys: List<NetKey>,

    /** Keys that join this only to nets that have a name of their own there. */
    val looseKeys: List<NetKey>,
    val netClasses: List<String>,
) : Comparable<BusSlot> {
    override fun compareTo(other: BusSlot): Int = id.compareTo(other.id)

    fun isSame(other: BusSlot): Boolean = id == other.id && claim == other.claim &&
        nameInBus == other.nameInBus && keys == other.keys && looseKeys == other.looseKeys && netClasses == other.netClasses
}

/** A part of a net or of a bus: what is connected on one sheet, or its way through a bus. */
internal class Part(val subnet: Subnet?, val slot: BusSlot?) : Comparable<Part> {
    val keys: List<NetKey> = subnet?.keys ?: slot?.keys.orEmpty()
    val looseKeys: List<NetKey> = slot?.looseKeys.orEmpty()
    var group: PartGroup? = null

    /** The group it was in before the last update that put it into another. */
    var before: PartGroup? = null

    /** The bus that the slot is of. */
    var bus: PartGroup? = null

    override fun compareTo(other: Part): Int = when {
        subnet != null && other.subnet != null -> subnet.compareTo(other.subnet)
        subnet != null -> -1
        other.subnet != null -> 1
        else -> {
            val first = keys.minOrNull()
            val second = other.keys.minOrNull()
            when {
                first != null && second != null && first != second -> first.compareTo(second)
                first != null && second == null -> -1
                first == null && second != null -> 1
                else -> checkNotNull(slot).compareTo(checkNotNull(other.slot))
            }
        }
    }
}

/** All parts of one net or bus, the first of them first. */
internal class PartGroup(val parts: List<Part>) {
    /** False once an update has put the parts into other groups. */
    var isCurrent: Boolean = true
    lateinit var state: NetState
    val itemCount: Int by lazy(LazyThreadSafetyMode.NONE) { parts.sumOf { it.subnet?.members?.size ?: 1 } }
}

/** Joins the parts that share a key, and does so again only for those that a change can touch. */
internal class Grouping {
    private class Joint {
        val parts = LinkedHashSet<Part>()
        val looseParts = LinkedHashSet<Part>()
        var subnets = 0
    }

    class Change(val dissolved: List<PartGroup>, val formed: List<PartGroup>)

    private val joints = HashMap<NetKey, Joint>()

    fun update(removed: Collection<Part>, added: Collection<Part>): Change {
        val dissolved = LinkedHashSet<PartGroup>()

        fun touch(part: Part) {
            part.group?.let { if (it.isCurrent) dissolved += it }
        }
        for (part in removed) {
            touch(part)
            detach(part, ::touch)
        }
        val gone = removed.toHashSet()
        for (part in added) attach(part, ::touch)
        for (group in dissolved) group.isCurrent = false
        val open = LinkedHashSet<Part>()
        for (group in dissolved) group.parts.filterNotTo(open) { it in gone }
        open += added
        val formed = mutableListOf<PartGroup>()
        for (part in open) if (part.group?.isCurrent != true) formed += group(part)
        return Change(dissolved.toList(), formed)
    }

    private inline fun attach(part: Part, touch: (Part) -> Unit) {
        for (key in part.keys) {
            val joint = joints.getOrPut(key) { Joint() }
            joint.parts.firstOrNull()?.let(touch)
            joint.parts += part
            if (part.subnet != null && joint.subnets++ == 0) joint.looseParts.forEach(touch)
        }
        for (key in part.looseKeys) {
            val joint = joints.getOrPut(key) { Joint() }
            if (joint.subnets > 0) touch(joint.parts.first())
            joint.looseParts += part
        }
    }

    private inline fun detach(part: Part, touch: (Part) -> Unit) {
        for (key in part.keys) {
            val joint = joints.getValue(key)
            joint.parts -= part
            if (part.subnet != null && --joint.subnets == 0) joint.looseParts.forEach(touch)
            if (joint.parts.isEmpty() && joint.looseParts.isEmpty()) joints -= key
        }
        for (key in part.looseKeys) {
            val joint = joints.getValue(key)
            joint.looseParts -= part
            if (joint.parts.isEmpty() && joint.looseParts.isEmpty()) joints -= key
        }
    }

    private fun group(start: Part): PartGroup {
        val found = linkedSetOf(start)
        val open = mutableListOf(start)
        val seen = HashSet<NetKey>()

        fun reach(part: Part) {
            if (found.add(part)) open += part
        }
        while (open.isNotEmpty()) {
            val part = open.removeLast()
            for (key in part.keys) {
                if (!seen.add(key)) continue
                val joint = joints.getValue(key)
                joint.parts.forEach(::reach)
                if (joint.subnets > 0) joint.looseParts.forEach(::reach)
            }
            for (key in part.looseKeys) {
                val joint = joints.getValue(key)
                if (joint.subnets == 0 || !seen.add(key)) continue
                joint.parts.forEach(::reach)
                joint.looseParts.forEach(::reach)
            }
        }
        val group = PartGroup(found.sorted())
        for (part in group.parts) {
            part.before = part.group
            part.group = group
        }
        return group
    }
}
