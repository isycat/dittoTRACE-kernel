package dittotrace.schematic.checks

import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.model.unescaped
import dittotrace.schematic.PinType
import dittotrace.schematic.connectivity.Claim
import dittotrace.schematic.connectivity.Connectable
import dittotrace.schematic.connectivity.Connectable.Kind
import dittotrace.schematic.connectivity.Island
import dittotrace.schematic.connectivity.NameSource
import dittotrace.schematic.connectivity.Net
import dittotrace.schematic.connectivity.Subnet

/** Checks each thing that hangs together on the sheet. */
internal fun SheetScope.checkSubnets() {
    wiring.islands.forEachIndexed { i, island ->
        val scope = SubnetScope(this, i, island)
        scope.checkFloatingWires()
        if (isFirstOfItsKind(i)) scope.check()
    }
}

/** A pin that names nets in place of a part, and drives them. */
internal val Connectable.isPowerFlag: Boolean get() = pin?.let { it.isOfPowerSymbol && it.type == PinType.POWER_OUTPUT } == true

private val Connectable.isNameLabel: Boolean
    get() = kind == Kind.LOCAL_LABEL || kind == Kind.GLOBAL_LABEL || kind == Kind.HIERARCHICAL_LABEL

private val Connectable.isNameLabelOrSheetPin: Boolean get() = isNameLabel || kind == Kind.SHEET_PIN

private class SubnetScope(private val scope: SheetScope, index: Int, private val island: Island) {
    private val subnet: Subnet = scope.nets.subnets[index]
    private val net: Net = scope.netOfSubnet(index)
    private val totals: NetTotals get() = scope.design.totalsOf(net)
    private val wiring = scope.wiring
    private val path = scope.place.path

    private inline fun find(test: (Connectable) -> Boolean): Connectable? = subnet.members.find(test)

    fun check() {
        checkNames()
        checkLooseEnds()
        checkBusAgainstNet()
        checkBuses()
        checkBusEntries()
        checkNoConnect()
        checkPins()
        checkLabels()
    }

    fun checkFloatingWires() {
        if (net.claim != null) return
        val wires = subnet.members.filter { it.kind == Kind.WIRE || it.kind == Kind.BUS_WIRE_ENTRY }.take(MAX_SHOWN)
        if (wires.isNotEmpty()) scope.report(Check.WIRES_LOOSE, wires[0].at, wires.map { it.id })
    }

    private fun checkNames() {
        val first = subnet.claims.firstOrNull() ?: return
        val strong = subnet.claims.filter { it.source.isStrong }
        if (strong.all { it.name == strong[0].name }) return
        val second = strong.find { it.name != first.name } ?: return
        val at = subnet.members.first { it.id == second.item.id }.at
        scope.report(
            Check.NAMES_CONFLICT,
            at,
            listOf(first.item.id, second.item.id),
            Placed.ALL,
            "Both ${first.name} and ${second.name} are attached to the same items; ${first.name} will be used in the netlist",
        )
    }

    private fun checkLooseEnds() {
        for (i in island.members) {
            val item = wiring.items[i]
            if (item.kind != Kind.WIRE && item.kind != Kind.BUS_WIRE_ENTRY) continue
            val isFirstLoose = wiring.isLoose(i, 1)
            val text = if (item.kind == Kind.WIRE) "Unconnected wire endpoint" else "Unconnected wire to bus entry"
            if (isFirstLoose) scope.report(Check.WIRE_END_LOOSE, item.at, listOf(item.id), text = text)
            if (wiring.isLoose(i, 2) && !(isFirstLoose && item.at == item.end)) {
                scope.report(Check.WIRE_END_LOOSE, item.end, listOf(item.id), text = text)
            }
        }
    }

    private fun isBus(item: Connectable): Boolean =
        item.kind == Kind.BUS || (item.isNameLabelOrSheetPin && scope.claimOf(item)?.bus != null)

    private fun checkBusAgainstNet() {
        val labels = subnet.members.filter { it.isNameLabelOrSheetPin }
        val hasBusLabel = labels.any { isBus(it) }
        val hasNetLabel = labels.any { !isBus(it) }
        val saysNet = island.hasWire || hasNetLabel
        val saysBus = island.hasBusLine || hasBusLabel
        val isOther = if (subnet.isBus) island.hasWire else island.hasBusLine
        if (!isOther && !(saysNet && saysBus)) return
        val bus = find { isBus(it) }
        val single = find { (it.kind == Kind.WIRE || it.isNameLabelOrSheetPin) && !isBus(it) }
        if (bus != null && single != null) scope.report(Check.BUS_WIRED_TO_NET, single.at, listOf(single.id, bus.id))
    }

    private fun checkBuses() {
        val claims = subnet.claims.filter { it.bus != null }
        val first = claims.firstOrNull() ?: return
        val otherKind = claims.find { it.bus?.isVector != first.bus?.isVector }
        if (otherKind != null) {
            val at = subnet.members.first { it.id == first.item.id }.at
            val items = listOf(first.item.id, otherKind.item.id)
            scope.report(Check.BUSES_CONFLICT, at, items, text = "Bus vector and bus group are graphically connected")
        } else if (subnet.isBus) {
            val names = namesIn(first).toSet()
            val stranger = claims.find { claim -> claim !== first && namesIn(claim).none { it in names } } ?: return
            val at = subnet.members.first { it.id == first.item.id }.at
            scope.report(Check.BUSES_CONFLICT, at, listOf(first.item.id, stranger.item.id))
        }
    }

    private fun namesIn(claim: Claim): List<String> = claim.bus?.members.orEmpty().map { it.name }

    /** The first bus that item [entry] touches. */
    private fun busAt(entry: Int): Int? {
        var bus: Int? = null
        wiring.forEachMet(entry) { other, _, _ -> if (wiring.items[other].kind == Kind.BUS) bus = minOf(bus ?: other, other) }
        return bus
    }

    private fun checkBusEntries() {
        val claim = net.claim
        if (net.isBus || claim == null || claim.source >= NameSource.GLOBAL_POWER) return
        for (i in island.members.filter { wiring.items[it].kind == Kind.BUS_WIRE_ENTRY }) {
            val entry = wiring.items[i]
            val bus = busAt(i) ?: continue
            val busNet = scope.netOf(bus)
            if (!busNet.isBus || net.id in busNet.members || net.id in busNet.otherMembers) continue
            scope.report(
                Check.NOT_A_BUS_MEMBER,
                entry.at,
                listOf(entry.id, wiring.items[bus].id),
                text = "Net ${unescaped(net.name)} is graphically connected to bus ${unescaped(busNet.name)}" +
                    " but is not a member of that bus",
            )
        }
    }

    /** Whether a bus that the net runs in is said to go nowhere on this sheet. */
    private val runsInUnconnectedBus: Boolean by lazy(LazyThreadSafetyMode.NONE) {
        net.buses.any { bus -> scope.design.nets[bus].subnets.any { it.place.path == path && it.hasNoConnect } }
    }

    private fun isOnUnconnectedPin(flag: Int): Boolean {
        var isMet = false
        wiring.forEachMet(flag) { other, _, _ -> if (wiring.items[other].pin?.type == PinType.NO_CONNECT) isMet = true }
        return isMet
    }

    private fun checkNoConnect() {
        val flagIndex = island.members.find { wiring.items[it].kind == Kind.NO_CONNECT } ?: return
        val flag = wiring.items[flagIndex]
        val ports = subnet.members.filter { it.kind == Kind.SHEET_PIN || it.kind == Kind.HIERARCHICAL_LABEL }
        if (subnet.isBus || ports.any { it.at == flag.at } || isOnUnconnectedPin(flagIndex)) return
        val pin = find { it.kind == Kind.PIN && !it.isPowerFlag }
        val hasOthers = pin != null || subnet.members.any { it.kind in OTHER_LABELS }
        if (ports.isNotEmpty() && !hasOthers) return
        when {
            totals.partPins > 1 ->
                scope.report(Check.NO_CONNECT_CONNECTED, pin?.at ?: flag.at, listOfNotNull(pin?.id, flag.id), Placed.FIRST)
            totals.partPins == 0 && !totals.hasLabel -> scope.report(Check.NO_CONNECT_LOOSE, flag)
        }
    }

    private fun checkPins() {
        if (subnet.hasNoConnect || runsInUnconnectedBus) return
        val pins = island.members.filter { wiring.items[it].let { item -> item.kind == Kind.PIN && !item.isPowerFlag } }
        for (i in pins) if (wiring.items[i].pin?.isOfPowerSymbol == true && isIdlePowerPin(i)) report(i)
        val chosen = pinToShow(pins) ?: return
        if (subnet.members.any { it.isNameLabelOrSheetPin }) return
        val ofParts = pins.filter { wiring.items[it].pin?.isOfPowerSymbol == false }
        if (ofParts.any { !isSamePin(it, ofParts[0]) } &&
            ofParts.indices.any { a -> (a + 1..<ofParts.size).any { !isSamePin(ofParts[a], ofParts[it]) } }
        ) {
            return
        }
        if (!isNamedElsewhere(wiring.items[chosen])) report(chosen)
    }

    private fun report(pin: Int) = scope.report(Check.PIN_NOT_CONNECTED, wiring.items[pin])

    /** The pin of a part that stands for all: a visible one, and a power input before others. */
    private fun pinToShow(pins: List<Int>): Int? {
        var chosen: Int? = null
        for (i in pins) {
            val pin = checkNotNull(wiring.items[i].pin)
            if (pin.isOfPowerSymbol || pin.type == PinType.NO_CONNECT || pin.type == PinType.FREE) continue
            val best = chosen?.let { wiring.items[it].pin }
            val isBetter = best == null || (!best.library.isVisible && pin.library.isVisible) ||
                (
                    best.library.isVisible == pin.library.isVisible && pin.type == PinType.POWER_INPUT &&
                        best.type != PinType.POWER_INPUT
                    )
            if (isBetter) chosen = i
        }
        return chosen
    }

    /** Whether a power symbol touches nothing, or nothing but other power symbols is on its whole net. */
    private fun isIdlePowerPin(i: Int): Boolean {
        if (!totals.isSignal) return true
        if (wiring.isAnyEndLoose(i)) return true
        val owner = wiring.items[i].item.id
        fun counts(other: Connectable) = when (other.kind) {
            Kind.PIN -> !other.isPowerFlag && other.item.id != owner
            Kind.WIRE, Kind.JUNCTION, Kind.NO_CONNECT, Kind.DIRECTIVE -> true
            else -> other.isNameLabelOrSheetPin
        }
        if (wiring.neighbours(i).any { counts(wiring.items[it]) }) return false
        var isAttached = false
        wiring.forEachMet(i) { other, _, _ ->
            val item = wiring.items[other]
            if (item.pin?.type == PinType.NO_CONNECT && counts(item)) isAttached = true
        }
        return !isAttached
    }

    private fun isSamePin(a: Int, b: Int): Boolean = wiring.isOnePin(a, b) || areStacked(wiring.items[a], wiring.items[b])

    private fun isNamedElsewhere(pin: Connectable): Boolean {
        if (net.ways.isNotEmpty()) return true
        val index = wiring.find(pin.id)
        return net.subnets.any { other ->
            other.claims.any { claim ->
                claim.source.isStrong && (other.place.path != path || !isSamePin(wiring.find(claim.item.id), index))
            }
        }
    }

    private fun checkLabels() {
        if (subnet.isBus) return
        val isOpen = totals.hasNoConnect || runsInUnconnectedBus
        val count = totals.connectionsFrom(path)
        for (i in island.members.filter { wiring.items[it].isNameLabel }) {
            val label = wiring.items[i]
            val isAlone = count == 0 || wiring.isAnyEndLoose(i) || (label.kind == Kind.LOCAL_LABEL && lacksPinHere(isOpen))
            if (isAlone) scope.report(Check.LABEL_LOOSE, label, Placed.NONE)
            if (count == 1 && !isOpen) scope.report(Check.LABEL_OF_ONE_PIN, label, Placed.NONE)
        }
    }

    /** Whether the net has its pins on other sheets only, and does not go on from this one. */
    private fun lacksPinHere(isOpen: Boolean): Boolean {
        val here = totals.on(path)
        val goesOn = isOpen || (here?.waysUpAndDown ?: 0) > if (net.ways.isEmpty()) 1 else 0
        return (here?.pins ?: 0) == 0 && totals.pins > 1 && !goesOn
    }

    private companion object {
        const val MAX_SHOWN = 4
    }
}

/** Whether pins of one symbol are drawn as one: at the same point, with the same name, and of types that go together. */
internal fun areStacked(a: Connectable, b: Connectable): Boolean {
    val first = a.pin ?: return false
    val second = b.pin ?: return false
    fun isPlain(type: PinType) = type == PinType.PASSIVE || type == PinType.FREE
    return a.item.id == b.item.id && a.at == b.at && first.name == second.name &&
        (first.type == second.type || isPlain(first.type) || isPlain(second.type))
}

/** Pins that nothing may be wired to, with what meets them. */
internal fun SheetScope.checkUnconnectedPins() {
    if (!findings.isOn(Check.NO_CONNECT_CONNECTED)) return
    for (meeting in wiring.meetings) {
        val items = meeting.members.map { wiring.items[it] }.sortedBy { it.id }
        val pins = items.filter { it.pin?.type == PinType.NO_CONNECT }
        if (pins.isEmpty()) continue
        val others = items.filter { it.pin?.type != PinType.NO_CONNECT && it.kind != Kind.NO_CONNECT && !it.isPowerFlag }
        if (others.isEmpty()) continue
        val shown = pins.take(MAX_PINS).let { it + others.take(MAX_PINS + 1 - it.size) }.map { it.id }
        report(Check.NO_CONNECT_CONNECTED, meeting.at, shown, text = "Pin with 'no connection' type is connected")
    }
}

/** Labels in the middle of wires that cross, and points where four things meet. */
internal fun SheetScope.checkCrossings() {
    for (meeting in wiring.meetings) {
        val items = meeting.members.map { wiring.items[it] }
        val label = items.filter { it.isNameLabel }.minByOrNull { it.id }
        if (label != null) {
            val wires = items.filter { it.kind.isLine && it.at != meeting.at && it.end != meeting.at }.map { it.id }.sorted()
            if (wires.size > 1) {
                val text = "Label connects more than one wire at ${meeting.at.x}, ${meeting.at.y}"
                report(Check.LABEL_ON_MANY_WIRES, meeting.at, listOf(label.id) + wires.take(MAX_PINS), text = text)
            }
        }
        if (findings.isOn(Check.FOUR_WAY_JUNCTION)) {
            checkFourWays(
                items,
                meeting.members.indices.filter {
                    meeting.ends[it].toInt() != 0
                },
                meeting.at,
            )
        }
    }
}

private fun SheetScope.checkFourWays(items: List<Connectable>, ending: List<Int>, at: Point) {
    val pins = items.filter { it.kind == Kind.PIN }.groupBy { it.item.id }.values
        .map { stack -> stack.minWith(compareBy({ it.pin?.library?.isVisible == false }, { it.id })).id }.sorted()
    val lines: List<Uuid> = ending.map { items[it] }.filter { it.kind.isLine }.map { it.id }.sorted()
    if (pins.size + lines.size < CROSSING) return
    report(Check.FOUR_WAY_JUNCTION, at, (pins + lines).take(CROSSING), text = "Four items connected at ${at.x}, ${at.y}")
}

private const val MAX_PINS = 3

/** How many ends make a crossing. */
private const val CROSSING = 4
private val OTHER_LABELS = setOf(Kind.LOCAL_LABEL, Kind.GLOBAL_LABEL, Kind.DIRECTIVE)
