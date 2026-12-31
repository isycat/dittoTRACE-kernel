package dittotrace.schematic.connectivity

import dittotrace.model.UuidPath

/** What else a net leads to. */
enum class Follow {
    /** The buses that a net runs through, and other buses of the same nets. */
    BUSES,

    /** The nets of a bus. */
    MEMBERS,
}

/** The names of the nets that carry signals here: of a bus those in it, of another net its own. */
fun Nets.signalsOf(net: Net): List<String> = (
    if (net.isBus) {
        net.members.map {
            this[it].name
        }
    } else {
        listOf(net.name)
    }
    ).filter { it.isNotEmpty() }.distinct().sortedWith(::compareNames)

/** All that is on [net] and what it leads to by [follow], by the sheet it is on and there by its id. */
fun Nets.itemsOf(net: Net, vararg follow: Follow): Map<UuidPath, List<Connectable>> {
    val found = LinkedHashSet<Int>()
    found += net.id
    if (Follow.MEMBERS in follow) found += net.members
    if (Follow.BUSES in follow) {
        sameBuses(net).mapNotNullTo(found) { this[it]?.id }
        val open = ArrayDeque(found)
        while (open.isNotEmpty()) for (bus in this[open.removeFirst()].buses) if (found.add(bus)) open += bus
    }
    val places = LinkedHashMap<UuidPath, MutableList<Int>>()
    for (id in found) {
        for (subnet in this[id].subnets) {
            val sheet = checkNotNull(sheet(subnet.place.path))
            val island = sheet.wiring.islands[sheet.subnetOf(subnet.id.id)]
            places.getOrPut(subnet.place.path) { mutableListOf() } += island.members.asList()
        }
    }
    return places.mapValues { (path, items) -> items.sorted().map { checkNotNull(sheet(path)).wiring.items[it] } }
}
