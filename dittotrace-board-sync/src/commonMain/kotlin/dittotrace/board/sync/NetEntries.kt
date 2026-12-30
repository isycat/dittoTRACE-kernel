package dittotrace.board.sync

import dittotrace.netlist.Netlist
import dittotrace.nets.NetClasses
import dittotrace.schematic.Schematic

/** A net that goes on under the name [new]. Where [isNameUsed], another net is called [old] now. */
data class NetRename(val old: String, val new: String, val isNameUsed: Boolean)

/** The names of single nets that a design says something of: the class that they are in, their colour, or the chain that has them. */
fun Schematic.namedNets(): Set<String> =
    settings.netClasses.run { patterns.filter { it.isLiteral }.map { it.pattern } + netColors.keys }.toSet() + netChains.flatMap { it.nets }

/**
 * This with what it says of single nets said of the names that these have now. What it says of the new name already is left, and so is
 * the old name.
 */
fun Schematic.withNetsRenamed(names: Map<String, String>): Schematic {
    val said = namedNets()
    val moved = names.filter { (old, new) -> old in said && new !in said }
    if (moved.isEmpty()) return this
    val classes: NetClasses = settings.netClasses.withRenamedNets(moved)
    val named = if (classes == settings.netClasses) this else withSettings(settings.copy(netClasses = classes))
    if (netChains.none { chain -> chain.nets.any(moved::containsKey) }) return named
    return named.withNetChains(netChains.map { chain -> chain.copy(nets = chain.nets.mapTo(LinkedHashSet()) { moved[it] ?: it }) })
}

/**
 * This, an edit of [before], with what is said of single nets said of them still where the edit has them called otherwise. A name that
 * another net has now stays with that. [netlistOf] is asked only where a design says something of single nets.
 */
fun Schematic.withNetEntriesKeptFrom(before: Schematic, netlistOf: (Schematic) -> Netlist): Schematic {
    if (settings.netClasses != before.settings.netClasses || netChains != before.netChains || before.namedNets().isEmpty()) return this
    return withNetsRenamed(
        renamedNets(netlistOf(before), netlistOf(this)).filter {
            !it.isNameUsed
        }.associate { it.old to it.new },
    )
}

/** The nets of [before] that are called otherwise in [after], going by their pins. One that was joined to another is not among them. */
fun renamedNets(before: Netlist, after: Netlist): List<NetRename> {
    val handles = before.nets.withIndex().associate { (i, net) -> i + 1 to net.name }
    val places = handles.entries.associate { (handle, name) -> name to handle }
    val taken = pinsOf(before).mapNotNull { (pin, net) -> places[net]?.let { pin to it } }.toMap()
    val wanted = pinsOf(after)
    val names = after.nets.mapTo(HashSet()) { it.name }
    val fates = netFates(handles.map { (handle, name) -> BoardNet(handle, name) }, taken, wanted, names)
    return fates.heirs.filterKeys { it !in fates.merged }.mapNotNull { (net, new) ->
        val old = handles.getValue(net)
        if (old == new) null else NetRename(old, new, isNameUsed = old in names)
    }
}

/** The net of each pin of [netlist], by name. */
private fun pinsOf(netlist: Netlist): Map<PinKey, String> =
    Design(netlist).parts.flatMap { part -> part.pins.map { PinKey(part.path, it.number) to it.net } }.toMap()
