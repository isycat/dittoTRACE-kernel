package dittotrace.schematic.connectivity

import dittotrace.expressions.Surroundings
import dittotrace.model.Table
import dittotrace.model.UuidPath
import dittotrace.schematic.BusAlias
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicTexts
import dittotrace.schematic.SheetFile
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.Symbol

/**
 * Finds the nets of a schematic, and after an edit finds again only what the edit can change: the wiring of the sheets that
 * were edited, and the nets that have a part there which is not what it was.
 */
class Connectivity(private val surroundings: Surroundings) {
    private class SheetState(
        val file: SheetFile,
        val pathName: String,
        val suffix: String,
        val insides: Set<UuidPath>,
        val wiring: SheetWiring,
        val parts: List<Part>,
    ) {
        var nets: SheetNets? = null
    }

    /** The wirings of a file, by the units its symbols have on the sheets that show it. */
    private class FileWirings(val file: SheetFile) {
        val byUnits = HashMap<List<Int>, SheetWiring>()

        fun isOf(file: SheetFile): Boolean = this.file.items === file.items && this.file.symbols === file.symbols
    }

    /** How much was done so far, to see that an edit costs no more than it has to. */
    class Work {
        var wiredSheets: Int = 0
            internal set
        var readSheets: Int = 0
            internal set
        var joinedNets: Int = 0
            internal set
        var joinedParts: Int = 0
            internal set
    }

    val work: Work = Work()

    private val places = HashMap<UuidPath, NetPlace>()
    private var sheets = emptyMap<UuidPath, SheetState>()
    private val wirings = HashMap<String, FileWirings>()
    private val busGroups = Grouping()
    private val netGroups = Grouping()
    private val busNames = NetNames()
    private val netNames = NetNames()
    private var aliases: List<BusAlias> = emptyList()
    private var buses = BusSchemas(aliases)
    private var last: Schematic? = null
    private var lastVariant = ""

    /** The nets of the schematic that was last given to [update]. */
    var nets: Nets = Nets(Table(), emptyMap(), NetChanges())
        private set

    fun update(schematic: Schematic, variant: String = ""): Nets {
        val isReadAgain = setAliases(schematic) or (schematic.settings !== last?.settings) or (variant != lastVariant)
        val reading = Reading(schematic, variant, isReadAgain)
        val states = LinkedHashMap<UuidPath, SheetState>()
        for (at in schematic.hierarchy.places) {
            val file = schematic.fileAt(at) ?: continue
            states[at.path] = reading.stateOf(at, file)
        }
        for ((path, state) in sheets) if (path !in states) reading.removed += state.parts
        sheets = states
        wirings.keys.retainAll(schematic.files.keys)
        places.keys.retainAll(states.keys)
        last = schematic
        lastVariant = variant
        nets = joined(reading.removed, reading.added)
        return nets
    }

    private fun setAliases(schematic: Schematic): Boolean {
        val now = schematic.settings.busAliases ?: schematic.files.values.flatMap { it.busAliases }
        if (now == aliases) return false
        aliases = now
        buses = BusSchemas(now)
        return true
    }

    /** Reads the sheets of [schematic] that may name or join things otherwise than they did. */
    private inner class Reading(private val schematic: Schematic, variant: String, private val isReadAgain: Boolean) {
        private val texts = SchematicTexts(PlacedSymbols(schematic, variant), surroundings)
        private val hasSuffixes = schematic.settings.usesReferenceSuffixes && schematic.hierarchy.hasReferenceSuffixes
        private val insides = schematic.hierarchy.places.filter { schematic.fileAt(it) != null }.groupBy({ it.parent?.path }, { it.path })
        val removed = mutableListOf<Part>()
        val added = mutableListOf<Part>()

        fun stateOf(at: SheetPlace, file: SheetFile): SheetState {
            val before = sheets[at.path]
            val pathName = texts.pathName(at, forNet = true)
            val inside = insides[at.path].orEmpty().toSet()
            if (before != null && before.file === file && !isReadAgain && !hasSuffixes && !before.wiring.hasVariables &&
                before.pathName == pathName && before.suffix == at.referenceSuffix && before.insides == inside
            ) {
                return before
            }
            work.readSheets++
            val wiring = wiringOf(at, file)
            val subnets = SubnetBuilder(at, placeOf(at.path), wiring, texts, buses) { sheet ->
                (at.path + sheet.id).takeIf { it in inside }?.let(::placeOf)
            }.build()
            val known = before?.parts.orEmpty().associateByTo(LinkedHashMap()) { it.subnet?.id }
            val parts = subnets.map { subnet ->
                val part = known[subnet.id]?.takeIf { it.subnet?.isSame(subnet) == true }
                if (part != null) part.also { known -= subnet.id } else Part(subnet, null).also { added += it }
            }
            removed += known.values
            return SheetState(file, pathName, at.referenceSuffix, inside, wiring, parts)
        }

        private fun placeOf(path: UuidPath) = places.getOrPut(path) { NetPlace(path) }

        private fun wiringOf(at: SheetPlace, file: SheetFile): SheetWiring {
            val path = checkNotNull(at.file)
            val known = wirings[path]?.takeIf { it.isOf(file) } ?: FileWirings(file).also { wirings[path] = it }
            val units = file.items.items.filterIsInstance<Symbol>().map { PlacedSymbol(at, it).unit }
            return known.byUnits.getOrPut(units) {
                work.wiredSheets++
                var next = 0
                SheetWiring.of(file) { units[next++] }
            }
        }
    }

    private fun joined(removed: List<Part>, added: List<Part>): Nets {
        val busChange = busGroups.update(removed.filter { it.subnet?.isBus == true }, added.filter { it.subnet?.isBus == true })
        val goneSlots = busChange.dissolved.flatMap { it.state.slots }.associateByTo(LinkedHashMap()) { it.slot?.item to it.slot?.index }
        val newSlots = busChange.formed.flatMap { bind(it, goneSlots) }
        val netChange = netGroups.update(
            removed.filter { it.subnet?.isBus == false } + goneSlots.values,
            added.filter { it.subnet?.isBus == false } + newSlots,
        )
        for (group in netChange.formed) group.state = NetState.ofNet(group)
        val formed = busChange.formed + netChange.formed
        work.joinedNets += formed.size
        work.joinedParts += formed.sumOf { it.parts.size }
        val publisher = Publisher(nets, removed + goneSlots.values, busChange.dissolved + netChange.dissolved, formed)
        publisher.continueNets()
        val renamedBuses = busNames.update(busChange.dissolved, busChange.formed, emptyMap())
        val table = publisher.publish(renamedBuses + nameNets(renamedBuses, busChange, netChange))
        for ((path, state) in sheets) if (state.nets == null || path in publisher.changedSheets) state.nets = netsOf(path, state)
        return Nets(table, sheets.mapValues { checkNotNull(it.value.nets) }, publisher.changes)
    }

    private fun netsOf(path: UuidPath, state: SheetState) = SheetNets(
        places.getValue(path),
        state.wiring,
        state.parts.map { checkNotNull(it.subnet) },
        IntArray(state.parts.size) { checkNotNull(state.parts[it].group).state.id },
    )

    /** Finds what runs through the bus that [group] is. Of [goneSlots] it takes back those that are as they were. */
    private fun bind(group: PartGroup, goneSlots: MutableMap<Pair<PlacedId?, Int?>, Part>): List<Part> {
        val (state, binding) = NetState.ofBus(group)
        group.state = state
        state.memberCount = binding.memberCount
        val made = mutableListOf<Part>()
        state.slots = binding.slots.map { slot ->
            val key = slot.item to slot.index
            val known = goneSlots[key]?.takeIf { it.slot?.isSame(slot) == true }
            if (known != null) goneSlots -= key
            (known ?: Part(null, slot).also { made += it }).also { it.bus = group }
        }
        return made
    }

    /** Names the nets that are new, and those that are named by a bus that is new or has a new name. */
    private fun nameNets(renamedBuses: Set<PartGroup>, busChange: Grouping.Change, netChange: Grouping.Change): Set<PartGroup> {
        val changed = LinkedHashSet(netChange.formed)
        val former = LinkedHashMap<PartGroup, String?>()
        for (group in netChange.formed) group.state.chooseName(group)
        for (bus in busChange.formed + renamedBuses) {
            for (slot in bus.state.slots) {
                val net = checkNotNull(slot.group)
                if (net in changed) continue
                val bucket = net.state.bucket
                net.state.chooseName(net)
                if (bucket == net.state.bucket) continue
                former[net] = bucket
                changed += net
            }
        }
        return netNames.update(netChange.dissolved, changed, former)
    }
}
