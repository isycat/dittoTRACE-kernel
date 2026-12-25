package dittotrace.board.sync

import dittotrace.model.StackedPins
import dittotrace.netlist.NetlistSource
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.PlacedSymbol

/** A placed [unit] of a part: its [pins] in the order that they correspond to those of other units, and the nets they are on. */
internal data class UnitPins(val unit: Int, val pins: List<String>, val nets: Map<String, String>)

/**
 * The unit that each of [units] is to be so that their symbols are where a board has their nets, which [onBoard] gives by pin.
 * Null where the board has not just exchanged whole units.
 */
internal fun unitsAsOnBoard(units: List<UnitPins>, onBoard: Map<String, String>): List<Int>? {
    fun nets(unit: UnitPins, of: Map<String, String>) = unit.pins.map { of[it].orEmpty() }
    val wanted = units.map { nets(it, onBoard) }
    val drawn = units.map { nets(it, it.nets) }
    val result = arrayOfNulls<Int>(units.size)
    for (i in units.indices) if (wanted[i] == drawn[i]) result[i] = units[i].unit
    val left = units.indices.filter { result[it] == null }.groupByTo(HashMap(), { drawn[it] }, { it })
    for (i in units.indices) {
        if (wanted[i] == drawn[i]) continue
        val symbol = left[wanted[i]]?.removeFirstOrNull() ?: return null
        result[symbol] = units[i].unit
    }
    return result.map { checkNotNull(it) }
}

/** The numbers of the pins of [unit], each by itself, from left to right and from top to bottom. */
internal fun LibrarySymbol.pinNumbers(unit: Int): List<String> = pins.filter { it.unit == 0 || it.unit == unit }
    .sortedWith(compareBy({ it.at.x }, { it.at.y }))
    .flatMap { StackedPins.parse(it.number).expanded() }.filter { it.isNotEmpty() }.distinct()

/**
 * The nets that a board has on the pins of a symbol, by the numbers of these, where [ofPads] has those of the pads. A pin whose
 * pads have none is on the net "". Null where the pads of one pin are on different nets.
 */
internal fun NetlistSource.boardNets(symbol: PlacedSymbol, ofPads: Map<String, String>): Map<String, String>? {
    val nets = HashMap<String, String>()
    for (pin in symbols.drawn(symbol)?.pins.orEmpty()) {
        val isDrawn = (pin.unit == 0 || pin.unit == symbol.unit) && (pin.bodyStyle == 0 || pin.bodyStyle == symbol.symbol.bodyStyle)
        if (!isDrawn) continue
        val net = padsOf(symbol, pin.number).mapTo(HashSet()) { ofPads[it].orEmpty() }.singleOrNull() ?: return null
        for (number in StackedPins.parse(pin.number).expanded()) if (nets.getOrPut(number) { net } != net) return null
    }
    return nets
}
