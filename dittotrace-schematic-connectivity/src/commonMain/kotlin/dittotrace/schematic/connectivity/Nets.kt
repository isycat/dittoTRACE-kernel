package dittotrace.schematic.connectivity

import dittotrace.model.Table
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.nets.NetClass
import dittotrace.nets.NetClassFinder
import dittotrace.nets.NetClasses
import dittotrace.schematic.NetFacts
import dittotrace.schematic.NetName
import dittotrace.schematic.SheetPlace

/** The way of a net through a bus: the claim that the bus makes for it, and what it is called on the sheets it joins there. */
class BusWay internal constructor(val claim: Claim, val names: List<Pair<NetPlace, String>>)

/** The [name] of a net, what of it comes before the [number] that tells it from others, and its name in the bus that names it. */
internal class NameParts(val name: String = "", val base: String = "", val number: Int = 0, val inBus: String? = null)

/** How a net and buses go together. See the members of [Net] of these names. */
internal class NetInBuses(
    val isBus: Boolean = false,
    val members: List<Int> = emptyList(),
    val buses: List<Int> = emptyList(),
    val otherMembers: List<Int> = emptyList(),
    val ways: List<BusWay> = emptyList(),
)

/** A net, or a bus of nets. */
class Net internal constructor(
    /** Tells the net from others for as long as it is there, whatever its name is. */
    val id: Int,
    private val naming: NameParts,

    /** The claim that names it. For a net that is named by a bus this is the claim of the bus. */
    val claim: Claim?,

    /** Its parts, each on one sheet, by the paths of the sheets. */
    val subnets: List<Subnet>,

    /** The classes that labels and rule areas put it in, by name. */
    val netClasses: List<String>,
    private val inBuses: NetInBuses,
) {
    /** The name that no other net has; empty where nothing on the net has a name to give. */
    val name: String get() = naming.name

    /** The [name] before a number was added to tell it from others, and that number, or 0. */
    val baseName: String get() = naming.base
    val number: Int get() = naming.number
    val isBus: Boolean get() = inBuses.isBus

    /** The nets of a bus, in its order. */
    val members: List<Int> get() = inBuses.members

    /** The buses it runs in, and nets that run in this bus only by another of its names. */
    val buses: List<Int> get() = inBuses.buses
    val otherMembers: List<Int> get() = inBuses.otherMembers

    /** Its ways through those buses. */
    val ways: List<BusWay> get() = inBuses.ways
    val schema: BusSchema? get() = claim?.bus

    /** The best names on the sheets that hold more than one subnet joined by names, for those subnets. */
    private val winners: Map<Subnet, Claim> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        if (isBus) return@lazy emptyMap()
        val named = subnets.filter { it.claims.isNotEmpty() }
        val sets = DisjointSets(named.size)
        val first = HashMap<NetKey, Int>()
        named.forEachIndexed { i, subnet ->
            for (key in subnet.keys) if (key.scope == NetKey.Scope.SHEET) first[key]?.let { sets.join(i, it) } ?: run { first[key] = i }
        }
        val winners = HashMap<Subnet, Claim>()
        for (group in named.indices.groupBy(sets::find).values) {
            if (group.size < 2) continue
            val best = group.map { named[it].claims[0] }.maxWith(Claim::compareStrength)
            for (i in group) winners[named[i]] = best
        }
        winners
    }

    /**
     * What the net is called on the sheet of [subnet], without the sheet. The [item] that names the subnet keeps its own name.
     * With [hasNumber] the number that tells the net from others is in it as well.
     */
    fun localName(subnet: Subnet, item: Uuid? = null, hasNumber: Boolean = false): String {
        val own = subnet.claims.firstOrNull()
        val winner = winners[subnet]?.takeIf { own?.item?.id != item } ?: own ?: claim
        val name = when {
            own == null -> naming.inBus ?: claim?.name.orEmpty()
            own.source == NameSource.PIN && claim?.source == NameSource.PIN -> baseName
            else -> winner?.name.orEmpty()
        }
        return if (!hasNumber || number == 0 || name.isEmpty()) name else winner?.bus?.numbered(name, number) ?: "${name}_$number"
    }

    override fun toString(): String = name.ifEmpty { "net $id" }
}

/** The nets on one sheet, where it is shown. */
class SheetNets internal constructor(
    val place: NetPlace,
    val wiring: SheetWiring,

    /** What is connected on the sheet, in the order of [SheetWiring.islands]. */
    val subnets: List<Subnet>,
    private val nets: IntArray,
) {
    fun netOf(subnet: Int): Int = nets[subnet]

    /** The id of the net that the item with [id] is on, or -1. */
    fun netOf(id: Uuid): Int = subnetOf(id).let { if (it < 0) -1 else nets[it] }

    /** The place in [subnets] of the one that the item with [id] is in, or -1. */
    fun subnetOf(id: Uuid): Int = wiring.find(id).let { if (it < 0) -1 else wiring.islandOf(it) }
}

/** What an update did to nets, by their names. */
class NetChanges internal constructor(
    val added: List<String> = emptyList(),
    val removed: List<String> = emptyList(),
    val renamed: Map<String, String> = emptyMap(),
    val merged: List<Pair<List<String>, String>> = emptyList(),
    val split: List<Pair<String, List<String>>> = emptyList(),

    /** The ids of the nets that are new or not what they were, and of those that are gone. */
    val changedNets: Set<Int> = emptySet(),
    val removedNets: Set<Int> = emptySet(),
) {
    val isEmpty: Boolean get() = changedNets.isEmpty() && removedNets.isEmpty()
}

/** The nets and buses of a schematic. */
class Nets internal constructor(
    /** All nets and buses, by their ids. */
    val all: Table<Net>,
    private val sheets: Map<UuidPath, SheetNets>,

    /** What the update that made this changed. */
    val changes: NetChanges,
) {
    private val byName by lazy(LazyThreadSafetyMode.PUBLICATION) {
        HashMap<String, Net>().also { map -> all.forEach { _, net -> if (net.name.isNotEmpty()) map[net.name] = net } }
    }

    /** The buses that have the same nets as others, by what they have the same. */
    private val busesByNets by lazy(LazyThreadSafetyMode.PUBLICATION) {
        all.items.filter { it.isBus && it.claim != null }.groupBy(::signature)
    }

    val names: Set<String> get() = byName.keys

    operator fun get(name: String): Net? = byName[name]
    operator fun get(id: Int): Net = all[id]

    fun sheet(path: UuidPath): SheetNets? = sheets[path]

    /** The net of an [item], or of a pin, on the sheet at [path]. */
    fun netOf(path: UuidPath, item: Uuid): Net? = sheets[path]?.netOf(item)?.let(all::find)

    /** The name on its sheet of the net that [item] is on, as [Net.localName] has it. */
    fun localName(path: UuidPath, item: Uuid, hasNumber: Boolean = false): String? {
        val sheet = sheets[path] ?: return null
        val at = sheet.subnetOf(item)
        return if (at < 0) null else all[sheet.netOf(at)].localName(sheet.subnets[at], item, hasNumber)
    }

    /** [classes] with those in it that labels and areas give to nets. */
    fun withLabelClasses(classes: NetClasses): NetClasses =
        classes.copy(labels = all.items.filter { it.netClasses.isNotEmpty() }.associate { it.name to it.netClasses.toSet() })

    /** The names of other buses on the same sheet that hold the same nets as [bus]. */
    fun sameBuses(bus: Net): List<String> =
        if (!bus.isBus || bus.claim == null) emptyList() else busesByNets[signature(bus)].orEmpty().filter { it !== bus }.map { it.name }

    private fun signature(bus: Net) = bus.claim?.path to bus.members.map { all[it].name }

    /** Answers for texts, with the classes that [classes] and the drawn nets themselves give. */
    fun facts(classes: NetClassFinder): NetFacts = object : NetFacts {
        override fun netOfPin(place: SheetPlace, symbol: Uuid, number: String): NetName? {
            val sheet = sheets[place.path] ?: return null
            val pins = sheet.wiring.pinsOf(symbol)
            val pin = pins.find { sheet.wiring.items[it].pin?.number == number } ?: return null
            return nameOf(place, sheet.wiring.items[pin].id)
        }

        override fun netOfLabel(place: SheetPlace, label: Uuid): NetName? = nameOf(place, label)

        override fun classOf(place: SheetPlace, item: Uuid): NetClass? = netOf(place.path, item)?.let { classes[it.name].values }

        private fun nameOf(place: SheetPlace, item: Uuid): NetName? {
            val net = netOf(place.path, item) ?: return null
            return NetName(net.name, localName(place.path, item).orEmpty(), classes[net.name].name)
        }
    }
}
