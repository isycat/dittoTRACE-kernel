package dittotrace.schematic.connectivity

import dittotrace.geometry.Point
import dittotrace.geometry.PointList
import dittotrace.geometry.convexHull
import dittotrace.geometry.squaredDistanceTo
import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.nets.NetClasses
import dittotrace.nets.NetPattern
import dittotrace.schematic.Label
import dittotrace.schematic.NetChain
import dittotrace.schematic.Passthrough
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Symbol

/**
 * The nets that a signal goes through, by their ids, and the symbols that lead it from one to another. [chain] says where it
 * ends and what its nets are called. Without [nets] it is a chain whose ends are not there.
 */
class FoundChain internal constructor(val chain: NetChain, val nets: Set<Int>, val symbols: Set<PlacedId>) {
    val name: String get() = chain.name

    override fun toString(): String = chain.toString()
}

/** The chains of nets of a schematic. */
class NetChains internal constructor(
    /** All the chains that could be, with names that suit them. */
    val possible: List<FoundChain>,

    /** The chains that the schematic has, in its order. */
    val chosen: List<FoundChain>,
    private val nets: Nets,
) {
    private val chosenOf: Map<Int, FoundChain> = HashMap<Int, FoundChain>().also { map ->
        for (chain in chosen) for (net in chain.nets) if (net !in map) map[net] = chain
    }
    private val possibleOf: Map<Int, FoundChain> = HashMap<Int, FoundChain>().also { map ->
        for (chain in possible) for (net in chain.nets) map[net] = chain
    }

    /** The chains that the schematic has, with the present references of their ends and names of their nets. */
    val upToDate: List<NetChain> get() = chosen.map { it.chain }

    operator fun get(name: String): FoundChain? = chosen.find { it.name == name }

    /** The chain with [net] that the schematic has. */
    fun of(net: Net): FoundChain? = chosenOf[net.id]

    /** The chain that two nets could both be in. */
    fun between(a: Net, b: Net): FoundChain? = possibleOf[a.id]?.takeIf { possibleOf[b.id] === it }

    /** What the chains say about the classes of their nets. */
    fun patterns(classes: NetClasses): List<NetPattern> = chosen.filter { it.chain.netClass in classes.classes }.flatMap { found ->
        found.nets.map { NetPattern(nets[it].name, found.chain.netClass) }
    }

    /** The chain [name] with the pin [end] in place of its first end or, not [isFirst], of its last; null where it cannot be so. */
    fun withEnd(name: String, isFirst: Boolean, end: NetChain.End): NetChain? {
        val found = get(name) ?: return null
        val chain = found.chain
        val net = end.path?.let { path -> end.pin?.let { nets.netOf(path, it) } }
        val other = if (isFirst) chain.to else chain.from
        val isOtherEnd = other?.pin == end.pin && other?.path == end.path
        if (net == null || net.id !in found.nets || isOtherEnd) return null
        return if (isFirst) chain.copy(from = end) else chain.copy(to = end)
    }
}

/** Finds the chains of nets of a schematic. After an edit it reads only the sheets again whose nets are other ones. */
class NetChainFinder {
    /** A symbol that leads from the net [a] to the net [b]. */
    private class Bridge(val a: Int, val b: Int, val symbol: PlacedId)

    /** What a sheet has for chains. */
    private class OnSheet(val nets: SheetNets, val bridges: List<Bridge>, val powerNets: Set<Int>)

    private val sheets = HashMap<UuidPath, OnSheet>()
    private val knownEnds = HashMap<NetChain.End, Pair<UuidPath, Uuid>>()

    /** The number of sheets read so far. */
    var readSheets: Int = 0
        private set

    fun find(symbols: PlacedSymbols, nets: Nets): NetChains {
        val places = symbols.schematic.hierarchy.places
        sheets.keys.retainAll(places.mapTo(HashSet()) { it.path })
        for (place in places) {
            val sheet = nets.sheet(place.path) ?: continue
            if (sheets[place.path]?.nets !== sheet) sheets[place.path] = read(sheet)
        }
        val bridges = places.flatMap { sheets[it.path]?.bridges.orEmpty() }
        val graph = BridgeGraph(nets)
        val powerNets = sheets.values.flatMapTo(HashSet()) { it.powerNets }
        for (bridge in bridges) graph.add(bridge.a, bridge.b, bridge.a in powerNets, bridge.b in powerNets)
        graph.leaveBranchesOut()

        val chosen = symbols.schematic.netChains
        val groups = graph.groups()
        val groupOf = HashMap<Int, Int>()
        groups.forEachIndexed { i, group -> for (net in group) groupOf[net] = i }
        val parts = List(groups.size) { LinkedHashSet<PlacedId>() }
        for (bridge in bridges) groupOf[bridge.a]?.let { if (it == groupOf[bridge.b]) parts[it] += bridge.symbol }
        val taken = chosen.mapTo(HashSet()) { it.name }
        var unnamed = 0
        val possible = groups.mapIndexed { i, group ->
            val name = labelOf(group.map(nets::get), taken) ?: "NetChain${++unnamed}"
            val (from, to) = ends(group.map(nets::get), symbols) ?: (null to null)
            FoundChain(NetChain(name, from, to, nets = group.mapTo(LinkedHashSet()) { nets[it].name }), group, parts[i])
        }
        val locator = EndLocator(symbols, nets)
        return NetChains(possible, chosen.map { found(it, locator, possible, groupOf, nets) }, nets)
    }

    private fun read(sheet: SheetNets): OnSheet {
        readSheets++
        val wiring = sheet.wiring
        val bridges = mutableListOf<Bridge>()
        val power = HashSet<Int>()
        val seen = HashSet<Uuid>()
        for (item in wiring.items) {
            val pin = item.pin ?: continue
            if (pin.power != null || pin.isOfPowerSymbol) power += sheet.netOf(item.id)
            val pins = if (seen.add(pin.symbol.id)) wiring.pinsOf(pin.symbol.id) else emptyList()
            if (pins.size != 2 || !leadsThrough(pin.symbol, pins, wiring)) continue
            val (a, b) = pins.map { sheet.netOf(wiring.islandOf(it)) }
            if (a != b) bridges += Bridge(a, b, PlacedId(sheet.place, pin.symbol.id))
        }
        return OnSheet(sheet, bridges, power)
    }

    /** Whether a signal goes on through [symbol]: where it says so, or where it stands in one line with a wire at each pin. */
    private fun leadsThrough(symbol: Symbol, pins: List<Int>, wiring: SheetWiring): Boolean {
        if (symbol.passthrough == Passthrough.BLOCK) return false
        val (a, b) = pins.map { pin -> wiring.neighbours(pin).map(wiring.items::get).filter { it.kind == Connectable.Kind.WIRE } }
        if (symbol.passthrough == Passthrough.FORCE) return a.any { it.isStraight } && b.any { it.isStraight }
        if (pins.any { wiring.items[it].pin?.power != null }) return false
        return a.any { one ->
            b.any { (one.isUpright && it.isUpright && one.at.x == it.at.x) || (one.isLevel && it.isLevel && one.at.y == it.at.y) }
        }
    }

    private val Connectable.isUpright get() = at.x == end.x
    private val Connectable.isLevel get() = at.y == end.y
    private val Connectable.isStraight get() = isUpright || isLevel

    /** The first of the names that local labels give to [nets] and that is not [taken]. */
    private fun labelOf(nets: List<Net>, taken: Set<String>): String? = nets.asSequence().flatMap { it.subnets }.flatMap { it.members }
        .filter { it.kind == Connectable.Kind.LOCAL_LABEL }
        .map { (it.item as Label).text.take(LONGEST_NAME).removePrefix("/") }
        .filter { it !in taken && it.isNotEmpty() }
        .minWithOrNull(::compareNames)

    /** The two pins on [nets] that are farthest from each other. */
    private fun ends(nets: List<Net>, symbols: PlacedSymbols): Pair<NetChain.End, NetChain.End>? {
        val pins = nets.flatMap { it.subnets }.flatMap { subnet ->
            subnet.members.mapNotNull {
                if (it.pin ==
                    null
                ) {
                    null
                } else {
                    subnet.place to it
                }
            }
        }
            .sortedWith(compareBy({ it.first }, { it.second.id }))
        if (pins.size < 2) return null
        val first = LinkedHashMap<Point, Int>()
        pins.forEachIndexed { i, (_, pin) -> if (pin.at !in first) first[pin.at] = i }
        val outer = when {
            first.size < SMALLEST_HULL -> first.values.sorted()
            else -> convexHull(PointList(first.size).also { points -> first.keys.forEach { points.add(it) } }).let { hull ->
                List(hull.size) { first.getValue(hull[it]) }.distinct().sorted()
            }
        }
        var best = 0 to 1
        var farthest = 0L
        for ((n, i) in outer.withIndex()) {
            for (j in outer.subList(n + 1, outer.size)) {
                val distance = pins[i].second.at.squaredDistanceTo(pins[j].second.at)
                if (distance > farthest) {
                    farthest = distance
                    best = i to j
                }
            }
        }
        fun end(at: Int): NetChain.End {
            val (place, item) = pins[at]
            val sheet = checkNotNull(symbols.schematic.hierarchy[place.path])
            val pin = checkNotNull(item.pin)
            return NetChain.End(symbols.reference(PlacedSymbol(sheet, pin.symbol), withUnit = false), pin.number, item.id, place.path)
        }
        return end(best.first) to end(best.second)
    }

    /** What [chain] is by what the schematic has now. */
    private fun found(chain: NetChain, locator: EndLocator, possible: List<FoundChain>, groupOf: Map<Int, Int>, nets: Nets): FoundChain {
        val from = chain.from?.let(locator::locate)
        val to = chain.to?.let(locator::locate)
        if (from == null || to == null) return FoundChain(chain, emptySet(), emptySet())
        val now = chain.copy(from = from.first, to = to.first)
        val group = groupOf[from.second]?.takeIf { groupOf[to.second] == it }
        if (group != null) {
            val match = possible[group]
            return FoundChain(now.copy(nets = match.chain.nets), match.nets, match.symbols)
        }
        val members = chain.nets.mapNotNull(nets::get)
        val symbols = members.flatMap { it.subnets }.flatMapTo(LinkedHashSet()) { subnet ->
            subnet.members.mapNotNull { item -> item.pin?.let { PlacedId(subnet.place, it.symbol.id) } }
        }
        return if (symbols.isEmpty()) {
            FoundChain(now, emptySet(), emptySet())
        } else {
            FoundChain(
                now,
                members.mapTo(LinkedHashSet()) {
                    it.id
                },
                symbols,
            )
        }
    }

    /** Finds the pins at the ends of chains. One that was found by its reference once is known from then on by its id. */
    private inner class EndLocator(private val symbols: PlacedSymbols, private val nets: Nets) {
        private val byReference by lazy(LazyThreadSafetyMode.NONE) {
            symbols.all.groupBy { symbols.reference(it, withUnit = false) }
        }

        /** The end with its present reference, and its net. */
        fun locate(end: NetChain.End): Pair<NetChain.End, Int>? {
            val pin = end.pin
            val (path, id) = if (pin != null) (end.path ?: onlySheetWith(pin)) to pin else knownEnds[end] ?: byReference(end) ?: return null
            if (pin == null && path != null) knownEnds[end] = path to id
            val sheet = path?.let(nets::sheet)
            val at = sheet?.wiring?.find(id) ?: -1
            val found = if (at < 0) null else sheet?.wiring?.items[at]?.pin
            val place = path?.let { symbols.schematic.hierarchy[it] }
            if (sheet == null || found == null || place == null) return null
            val reference = symbols.reference(PlacedSymbol(place, found.symbol), withUnit = false)
            return NetChain.End(reference, found.number, id, path) to sheet.netOf(sheet.wiring.islandOf(at))
        }

        private fun onlySheetWith(pin: Uuid) = symbols.schematic.hierarchy.places.map { it.path }
            .filter { path -> nets.sheet(path)?.wiring?.find(pin)?.let { it >= 0 } == true }.singleOrNull()

        private fun byReference(end: NetChain.End): Pair<UuidPath, Uuid>? = byReference[end.reference].orEmpty().flatMap { symbol ->
            val wiring = nets.sheet(symbol.place.path)?.wiring ?: return@flatMap emptyList()
            wiring.pinsOf(symbol.symbol.id).map(wiring.items::get).filter {
                it.pin?.number == end.number
            }.map { symbol.place.path to it.id }
        }.singleOrNull()
    }

    private companion object {
        const val LONGEST_NAME = 512
        const val SMALLEST_HULL = 16
    }
}
