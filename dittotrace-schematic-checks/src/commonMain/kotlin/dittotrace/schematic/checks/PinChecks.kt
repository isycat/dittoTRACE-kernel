package dittotrace.schematic.checks

import dittotrace.geometry.squaredDistanceTo
import dittotrace.model.Severity
import dittotrace.model.StackedPins
import dittotrace.model.Uuid
import dittotrace.model.compareNatural
import dittotrace.schematic.PinType
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PowerScope
import dittotrace.schematic.SheetPlace
import dittotrace.schematic.connectivity.Connectable
import dittotrace.schematic.connectivity.Net

/** Checks the pins of the symbols on a sheet one by one. */
internal fun SheetScope.checkPinsOfSymbols() {
    for (symbol in symbols) {
        val pins = wiring.pinsOf(symbol.symbol.id)
        checkPowerPins(pins)
        for (i in pins) {
            val item = wiring.items[i]
            if (!StackedPins.parse(checkNotNull(item.pin).number).isValid) report(Check.STACKED_PIN_SYNTAX, item)
        }
        checkGround(pins)
        checkPinsOfOneNumber(symbol, pins)
    }
}

private fun SheetScope.checkPowerPins(pins: List<Int>) {
    fun firstOfEach(test: (Int) -> Boolean) = pins.filter(test).let { list ->
        list.filterIndexed { at, pin -> (0..<at).none { wiring.isOnePin(list[it], pin) } }
    }
    for (i in firstOfEach { isWiredHiddenPower(it) }) report(Check.WIRED_HIDDEN_POWER, wiring.items[i])
    val nameless = firstOfEach {
        wiring.items[it].let { item ->
            item.pin?.isOfPowerSymbol == true && item.pin?.power != null &&
                nameOf(item).isBlank()
        }
    }
    for (i in nameless) report(Check.EMPTY_POWER_VALUE, wiring.items[i])
}

/** Whether a hidden power input, which has the net of its own name everywhere, is wired to something as well. */
private fun SheetScope.isWiredHiddenPower(i: Int): Boolean {
    val pin = wiring.items[i].pin ?: return false
    return !pin.isOfPowerSymbol && pin.power == PowerScope.GLOBAL && wiring.islands[wiring.islandOf(i)].hasWire
}

private fun isGround(name: String): Boolean = name.uppercase().let {
    "GND" in it || it == "EARTH" || it.startsWith("EARTH_") || it == "VSS" || it == "VSSA"
}

/** Pins named as ground that are not on ground, for symbols that are on ground with another of their pins. */
private fun SheetScope.checkGround(pins: List<Int>) {
    if (!findings.isOn(Check.GROUND_PIN_NOT_GROUND)) return
    val power = pins.filter { i -> wiring.items[i].pin?.type.let { it == PinType.POWER_INPUT || it == PinType.POWER_OUTPUT } }
    val (grounded, others) = power.partition { i -> netOf(i).let { isGround(it.name.removePrefix(it.claim?.path.orEmpty())) } }
    if (grounded.isEmpty()) return
    for (i in others) {
        val name = wiring.items[i].pin?.name.orEmpty()
        if (isGround(name)) report(Check.GROUND_PIN_NOT_GROUND, wiring.items[i], text = "Pin $name not connected to ground net")
    }
}

/** Pins of one number that are on different nets, where the symbol does not say that they are joined inside. */
private fun SheetScope.checkPinsOfOneNumber(symbol: PlacedSymbol, pins: List<Int>) {
    if (!findings.isOn(Check.DUPLICATE_PINS) || design.symbols.drawn(symbol)?.joinsPinsOfOneNumber != false) return
    for ((number, same) in pins.groupBy { wiring.items[it].pin?.number.orEmpty() }) {
        val first = same[0]
        val other = same.find { netOf(it).name != netOf(first).name } ?: continue
        val names = listOf(first, other).joinToString(" and ") { i -> netOf(i).name.ifEmpty { "<no net>" } }
        report(
            Check.DUPLICATE_PINS,
            wiring.items[first].at,
            listOf(wiring.items[first].id, wiring.items[other].id),
            Placed.ALL,
            "Pin $number on symbol '${design.reference(symbol)}' is connected to different nets: $names",
        )
    }
}

/** What a type of pin is called in messages. */
internal val PinType.label: String
    get() = when (this) {
        PinType.INPUT -> "Input"
        PinType.OUTPUT -> "Output"
        PinType.BIDIRECTIONAL -> "Bidirectional"
        PinType.TRI_STATE -> "Tri-state"
        PinType.PASSIVE -> "Passive"
        PinType.FREE -> "Free"
        PinType.UNSPECIFIED -> "Unspecified"
        PinType.POWER_INPUT -> "Power input"
        PinType.POWER_OUTPUT -> "Power output"
        PinType.OPEN_COLLECTOR -> "Open collector"
        PinType.OPEN_EMITTER -> "Open emitter"
        PinType.NO_CONNECT -> "Unconnected"
    }

/** A pin on a net, with the name of its part. */
internal class NetPin(val item: Connectable, val place: SheetPlace, val reference: String) : Comparable<NetPin> {
    val type: PinType get() = checkNotNull(item.pin).type

    override fun compareTo(other: NetPin): Int {
        var order = compareNatural(reference, other.reference)
        if (order == 0) order = compareNatural(checkNotNull(item.pin).number, checkNotNull(other.item.pin).number)
        if (order == 0) order = place.path.compareTo(other.place.path)
        return if (order == 0) item.id.compareTo(other.item.id) else order
    }
}

internal fun Design.pinsOf(net: Net): List<NetPin> {
    val references = HashMap<Pair<SheetPlace, Uuid>, String>()
    return net.subnets.flatMap { subnet ->
        val place = schematic.hierarchy[subnet.place.path] ?: return@flatMap emptyList()
        subnet.members.mapNotNull { item ->
            val symbol = item.pin?.symbol ?: return@mapNotNull null
            NetPin(item, place, references.getOrPut(place to symbol.id) { reference(PlacedSymbol(place, symbol)) })
        }
    }.sorted()
}

/** Checks what the pins of a [net] do to each other, and whether anything drives them. */
internal fun Design.checkPins(net: Net, findings: Findings) {
    if (net.isBus || net.name.isEmpty()) return
    val pins = pinsOf(net)
    if (pins.isEmpty()) return
    PinConflicts(this, pins, findings).report()
    checkDriver(net, pins, findings)
}

/** The rules for pairs of pins, for the checks that are on. */
private class PinRulesInUse(design: Design, private val findings: Findings) {
    private val rules = design.settings.pinRules

    fun conflict(a: PinType, b: PinType): Check? = when (rules[a, b]) {
        Severity.ERROR -> Check.PIN_CONFLICT
        Severity.WARNING -> Check.PIN_CONFLICT_WARNING
        Severity.IGNORED, Severity.EXCLUDED -> null
    }?.takeIf(findings::isOn)
}

private fun conflictOf(check: Check, pin: NetPin, other: NetPin, by: String = "") = Violation(
    check,
    pin.place.path,
    pin.item.at,
    listOf(pin.item.id, other.item.id),
    "Pins of type ${pin.type.label} and ${other.type.label} are connected$by",
    listOf(pin.place.path, other.place.path),
)

/** Checks what pins do to each other that are on different [nets] of the chain [name]. */
internal fun Design.checkChain(name: String, nets: List<Net>, findings: Findings) {
    val rules = PinRulesInUse(this, findings)
    val pins = nets.flatMap { net -> pinsOf(net).map { it to net } }
    val types = pins.mapTo(LinkedHashSet()) { it.first.type }
    val partners = types.associateWith { type -> types.filterTo(HashSet()) { rules.conflict(type, it) != null } }
    val open = pins.filter { partners.getValue(it.first.type).isNotEmpty() }.sortedWith(compareBy { it.first })
    for ((i, first) in open.withIndex()) {
        val (pin, net) = first
        val others = partners.getValue(pin.type)
        for ((other, otherNet) in open.subList(i + 1, open.size)) {
            if (net === otherNet || other.type !in others) continue
            findings.add(conflictOf(rules.conflict(pin.type, other.type) ?: continue, pin, other, " via net chain $name"))
        }
    }
}

/**
 * Pairs of pins that may not be on one net. A pin that is in many such pairs is reported once, with the nearest of the
 * others: the pins whose types are the least usual come first, as they are the ones most likely wrong.
 */
private class PinConflicts(design: Design, private val pins: List<NetPin>, private val findings: Findings) {
    private val left: Map<PinType, LinkedHashSet<Int>> = pins.indices.groupByTo(LinkedHashMap()) { pins[it].type }
        .mapValues { LinkedHashSet(it.value) }

    private val rules = PinRulesInUse(design, findings)

    fun report() {
        val conflicting = left.keys.associateWith { type -> left.keys.filter { rules.conflict(type, it) != null } }
            .filterValues { it.isNotEmpty() }
        val types = conflicting.keys.sortedByDescending { WEIGHTS.indexOf(it) }
        for (type in types) {
            for (i in left.getValue(type).toList()) {
                left.getValue(type) -= i
                report(i, conflicting.getValue(type))
            }
        }
    }

    private fun report(i: Int, types: List<PinType>) {
        val pin = pins[i]
        var nearest = -1
        var distance = Long.MAX_VALUE
        for (type in types) {
            for (j in left.getValue(type)) {
                val other = pins[j]
                val isHere = other.place === pin.place
                if (isHere && areStacked(pin.item, other.item)) continue
                val away = if (isHere) pin.item.at.squaredDistanceTo(other.item.at) else Long.MAX_VALUE
                val isBetter = away < distance || (away == distance && if (isHere) j < nearest else j > nearest)
                if (nearest < 0 || isBetter) {
                    nearest = j
                    distance = away
                }
            }
        }
        if (nearest < 0) return
        val other = pins[nearest]
        val check = rules.conflict(pin.type, other.type) ?: return
        findings.add(conflictOf(check, pin, other))
    }

    private companion object {
        val WEIGHTS = listOf(
            PinType.NO_CONNECT,
            PinType.POWER_OUTPUT,
            PinType.POWER_INPUT,
            PinType.OUTPUT,
            PinType.BIDIRECTIONAL,
            PinType.TRI_STATE,
            PinType.INPUT,
            PinType.OPEN_EMITTER,
            PinType.OPEN_COLLECTOR,
            PinType.PASSIVE,
            PinType.UNSPECIFIED,
            PinType.FREE,
        )
    }
}

/** What settles a net without a driver. */
private val SUPPLIES = setOf(PinType.POWER_OUTPUT, PinType.NO_CONNECT)

private val DRIVERS = setOf(PinType.OUTPUT, PinType.POWER_OUTPUT, PinType.PASSIVE, PinType.TRI_STATE, PinType.BIDIRECTIONAL)

/** Whether another net of the chain that [net] is in gives it power. */
private fun Design.isDrivenThroughChain(net: Net): Boolean = chains.of(net)?.nets.orEmpty().any { id ->
    id != net.id && nets[id].subnets.any { subnet -> subnet.members.any { it.pin?.type == PinType.POWER_OUTPUT } }
}

private fun Design.checkDriver(net: Net, pins: List<NetPin>, findings: Findings) {
    val isPower = pins.any { it.type == PinType.POWER_INPUT }
    val check = if (isPower) Check.POWER_NOT_DRIVEN else Check.PIN_NOT_DRIVEN
    if (!findings.isOn(check)) return
    val settling = if (isPower) SUPPLIES else SUPPLIES + DRIVERS
    val isSettled = pins.any { it.type in settling } || totalsOf(net).hasNoConnect
    if (isSettled || (isPower && isDrivenThroughChain(net))) return
    val inputs = pins.filter { it.type == if (isPower) PinType.POWER_INPUT else PinType.INPUT }
    val driven = inputs.find { !isPower && it.item.pin?.library?.isVisible == true } ?: inputs.firstOrNull() ?: return
    val path = driven.place.path
    findings.add(Violation(check, path, driven.item.at, listOf(driven.item.id), check.title, listOf(path)))
}
