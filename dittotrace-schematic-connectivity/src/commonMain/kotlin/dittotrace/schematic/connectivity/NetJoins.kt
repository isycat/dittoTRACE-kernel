package dittotrace.schematic.connectivity

import dittotrace.expressions.Surroundings
import dittotrace.model.UuidPath
import dittotrace.schematic.Schematic

/** Nets that were apart and are one now. */
data class NetJoin(val nets: List<String>, val into: String)

/**
 * Tells which nets an edit would join, before it is made, such as while items are dragged over others. It keeps what it knows of the
 * schematic, so to ask again costs only what is different.
 */
class NetForecast(surroundings: Surroundings) {
    private val connectivity = Connectivity(surroundings)

    /** The nets of [now] that are one in [then]. Pins that nothing is joined to are no nets for this. */
    fun joins(now: Schematic, then: Schematic, variant: String = ""): List<NetJoin> {
        if (now === then) return emptyList()
        val before = connectivity.update(now, variant)
        return connectivity.update(then, variant).joinsSince(before)
    }
}

/** The nets that were apart in [before], the state just before this, and are one now. */
fun Nets.joinsSince(before: Nets): List<NetJoin> = changes.changedNets.mapNotNull { all.find(it) }.filter { !it.isBus }.mapNotNull { net ->
    val from = LinkedHashMap<Int, Net>()
    for (subnet in net.subnets) {
        val path: UuidPath = subnet.place.path
        for (member in subnet.members) before.netOf(path, member.id)?.let { from.getOrPut(it.id) { it } }
    }
    val joined = from.values.filter { !it.isBus && it.joinsSomething }
    if (joined.size < 2) null else NetJoin(joined.map { it.name }.sortedWith(::compareNames), net.name)
}.sortedBy { it.into }

/** Whether there is more on the net than one pin with nothing but wires. */
private val Net.joinsSomething: Boolean get() {
    val holders = subnets.flatMap { subnet -> subnet.members.filter { it.kind == Connectable.Kind.PIN || it.kind.isLabel } }
    return holders.size > 1 || holders.any { it.kind != Connectable.Kind.PIN }
}
