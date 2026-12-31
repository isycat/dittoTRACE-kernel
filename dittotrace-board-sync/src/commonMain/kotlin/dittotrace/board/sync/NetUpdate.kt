package dittotrace.board.sync

import dittotrace.drawing.StyledText
import dittotrace.drawing.TextFormat
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.model.isGeneratedNetName
import dittotrace.schematic.Label
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.PinDirection
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.Spin
import dittotrace.schematic.Symbol
import dittotrace.schematic.connectivity.Claim
import dittotrace.schematic.connectivity.Connectable
import dittotrace.schematic.connectivity.NameSource
import dittotrace.schematic.connectivity.Net
import dittotrace.schematic.connectivity.Subnet
import dittotrace.schematic.editing.SheetDraft

/**
 * Has the nets of a schematic be called as on the board. What names a net is changed all over it, so that it stays one. A net that
 * the board has called itself, or has joined to several others, stays as it is.
 */
internal class NetUpdate(
    private val change: SchematicChange,
    private val linked: List<Linked>,
    private val swapped: Set<Linked>,
    private val swapsPins: Boolean,
    private val labelSize: Int,
) {
    private val source = change.source
    private val nets = source.nets
    private val hierarchy = change.schematic.hierarchy

    /** A pin that is on a net of the schematic, and what the board calls the net of its pads. */
    private class PinNet(val of: Linked, val pin: Connectable, val net: Net, val onBoard: String) {
        val number: String get() = checkNotNull(pin.pin).number
        val isSame: Boolean get() = shortName(net.name) == onBoard
    }

    fun run() {
        val byNet = LinkedHashMap<Int, MutableList<PinNet>>()
        for (it in linked) {
            if (it in swapped) continue
            val pins = pinsOf(it)
            val exchanged = if (swapsPins) swapPins(it, pins) else emptySet()
            for (pin in pins) if (pin !in exchanged) byNet.getOrPut(pin.net.id) { ArrayList() } += pin
        }
        for (pins in byNet.values) {
            val names = pins.mapTo(LinkedHashSet()) { it.onBoard }
            if (names.size > 1) {
                change.fail("Net ${pins[0].net.name} is several on the board: ${names.joinToString()}.")
            } else if (!pins[0].isSame) {
                rename(pins[0])
            }
        }
    }

    private fun pinsOf(it: Linked): List<PinNet> {
        val sheet = nets.sheet(it.placed.place.path) ?: return emptyList()
        val covered = HashSet<String>()
        val pins = sheet.wiring.pinsOf(it.placed.symbol.id).mapNotNull { at ->
            val item = sheet.wiring.items[at]
            val pads = source.padsOf(it.placed, checkNotNull(item.pin).number)
            covered += pads
            val names = pads.mapNotNullTo(LinkedHashSet()) { pad -> it.nets[pad] }
            val net = nets.netOf(it.placed.place.path, item.id)
            if (names.size > 1) change.fail("The pads of pin ${item.pin?.number} of ${change.name(it.placed)} are on several nets.")
            val name = names.singleOrNull()?.takeIf { name -> !isGeneratedNetName(name) }
            if (name == null || net == null) null else PinNet(it, item, net, name)
        }
        if ((source.symbols.drawn(it.placed)?.unitCount ?: 1) == 1) {
            for (pad in it.nets.keys - covered) change.fail("Cannot find pin $pad of ${change.name(it.placed)}.")
        }
        return pins
    }

    /** Has pins take each other's place that have each other's net on the board. Gives those that did. */
    private fun swapPins(it: Linked, pins: List<PinNet>): Set<PinNet> {
        val left = pins.filterTo(LinkedHashSet()) { pin -> !pin.isSame && pin.pin.pin?.power == null }
        val byNets = left.groupByTo(HashMap()) { pin -> shortName(pin.net.name) to pin.onBoard }
        val done = LinkedHashSet<PinNet>()
        val pairs = ArrayList<Pair<PinNet, PinNet>>()
        for (pin in left) {
            if (pin in done) continue
            val other = byNets[pin.onBoard to shortName(pin.net.name)]?.find { it !in done } ?: continue
            pairs += pin to other
            done += pin
            done += other
        }
        if (pairs.isEmpty()) return done
        val name = change.name(it.placed)
        if (hierarchy.showing(it.placed.place.file.orEmpty()).size > 1) {
            for ((a, b) in pairs) change.warn("Pins ${a.number} and ${b.number} of $name cannot be swapped, as several sheets show it.")
            return done
        }
        change.edit(it.placed) { symbol -> withSwapped(symbol, pairs) }
        for ((a, b) in pairs) change.did("Swapped pins ${a.number} and ${b.number} of $name.")
        return done
    }

    private fun SheetDraft.withSwapped(symbol: Symbol, pairs: List<Pair<PinNet, PinNet>>): Symbol {
        val library = file.librarySymbol(symbol) ?: return symbol
        val places = HashMap<LibraryPin, LibraryPin>()
        for ((a, b) in pairs) {
            val (first, second) = listOf(a, b).map { checkNotNull(it.pin.pin).library }
            places[first] = second
            places[second] = first
        }
        val items = library.items.map { item ->
            val other = places[item]
            if (item is LibraryPin && other != null) item.copy(at = other.at, direction = other.direction, length = other.length) else item
        }
        val name = keep(library.copy(items = items))
        return symbol.copy(localName = name.takeIf { it != "${symbol.source}" })
    }

    private fun rename(pin: PinNet) {
        val (net, to) = pin.net to pin.onBoard
        val place = pin.of.placed.place
        val from = shortName(net.name)
        val sheet = checkNotNull(nets.sheet(place.path))
        val claim = sheet.subnets[sheet.subnetOf(pin.pin.id)].claims.firstOrNull()
        if (net.buses.isNotEmpty()) return change.fail("Net $from cannot be called $to, as it is part of a bus.")
        if (claim == null || claim.source == NameSource.PIN) return addLabel(pin, place)
        val named = net.subnets.flatMap { subnet -> subnet.claims.filter { it.name == claim.name }.map { subnet to it } }
        if (named.any { (_, it) -> it.source == NameSource.GLOBAL_POWER || it.source == NameSource.LOCAL_POWER }) {
            return change.fail("Net $from cannot be called $to, as a power symbol names it.")
        }
        change.did("Changed net $from to $to.")
        for ((subnet, it) in named) rename(subnet, it, to)
    }

    private fun rename(subnet: Subnet, claim: Claim, to: String) {
        val place = hierarchy[subnet.place.path] ?: return
        val member = subnet.members.first { it.id == claim.item.id }
        val old = when (val item = member.item) {
            is Label -> item.text
            else -> member.sheetPin?.name ?: return
        }
        when (claim.source) {
            NameSource.HIERARCHICAL_LABEL -> renamePort(place, old, to)
            NameSource.SHEET_PIN -> renamePort(hierarchy[place.path + member.item.id] ?: return, old, to)
            else -> renameItem(place.file.orEmpty(), member.item.id, old, to)
        }
    }

    /** Renames the labels inside of a sheet that lead out of it as [old], and the pins of all sheets that show the same. */
    private fun renamePort(inside: SheetPlace, old: String, to: String) {
        val file = inside.file ?: return
        for (item in change.schematic.files[file]?.items?.items.orEmpty()) {
            if (item is Label && item.kind == Label.Kind.HIERARCHICAL && item.text == old) renameItem(file, item.id, old, to)
        }
        for (place in hierarchy.showing(file)) renameItem(place.parent?.file ?: continue, place.sheet?.id ?: continue, old, to)
    }

    private fun renameItem(file: String, id: Uuid, old: String, to: String) {
        fun StyledText.renamed() = if (text == old) copy(text = to) else this
        val draft = change.draft(file)
        val handle = change.handle(file, id)
        when (val item = draft[handle]) {
            is Label -> draft[handle] = item.copy(content = item.content.renamed())
            is Sheet -> draft[handle] = item.copy(pins = item.pins.map { it.copy(content = it.content.renamed()) })
            else -> Unit
        }
    }

    private fun addLabel(pin: PinNet, place: SheetPlace) {
        change.did("Added label ${pin.onBoard} at pin ${pin.number} of ${change.name(pin.of.placed)}.")
        val draft = change.draft(place.file.orEmpty())
        val direction = checkNotNull(pin.pin.pin).library.direction
        val size = labelSize
        val format = away(pin.of.placed.symbol, direction).applyTo(TextFormat(Point(size, size)))
        draft.add(Label(draft.newId(), Label.Kind.LOCAL, StyledText(pin.onBoard, format), pin.pin.at))
    }

    /** The way that a text goes from a pin so that it leaves the symbol. */
    private fun away(symbol: Symbol, direction: PinDirection): Spin = when (symbol.orientation.apply(direction.step)) {
        PinDirection.RIGHT.step -> Spin.LEFT
        PinDirection.LEFT.step -> Spin.RIGHT
        PinDirection.UP.step -> Spin.BOTTOM
        else -> Spin.UP
    }
}
