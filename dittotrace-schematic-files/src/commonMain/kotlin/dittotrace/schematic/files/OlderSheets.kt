package dittotrace.schematic.files

import dittotrace.files.KicadFormat
import dittotrace.model.StackedPins
import dittotrace.model.Table
import dittotrace.schematic.Group
import dittotrace.schematic.LibraryPin
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.SheetFile
import dittotrace.schematic.editing.withPinUnstacked

/** A file of a schematic as a version of KiCad can hold it, and what was [lost] of it on the way. */
class OlderSheet(val file: SchematicFile, val lost: Set<SheetLoss>)

/** A symbol of a library as a version of KiCad can hold it, and what was [lost] of it on the way. */
class OlderSymbol(val symbol: LibrarySymbol, val lost: Set<SheetLoss>)

/** This without what the files of [format], which is not older than KiCad 10, cannot say. What can be drawn in another way there is. */
fun SchematicFile.limitedTo(format: KicadFormat): OlderSheet {
    if (isAllKept(format)) return OlderSheet(this, emptySet())
    val lost = linkedSetOf<SheetLoss>()
    if (netChains.isNotEmpty()) lost += SheetLoss.NET_CHAINS
    return OlderSheet(copy(sheet = SheetBefore11(sheet, lost).sheet(), netChains = emptyList()), lost)
}

/** This without what the files of [format], which is not older than KiCad 10, cannot say. What can be drawn in another way there is. */
fun LibrarySymbol.limitedTo(format: KicadFormat): OlderSymbol {
    if (isAllKept(format)) return OlderSymbol(this, emptySet())
    val lost = linkedSetOf<SheetLoss>()
    return OlderSymbol(SymbolBefore11(lost).symbol(this), lost)
}

private fun isAllKept(format: KicadFormat): Boolean {
    require(format >= KicadFormat.KICAD_10) { "Schematics are not written for KiCad 9" }
    return format == KicadFormat.KICAD_11
}

/** Takes away what is new in KiCad 11 from [sheet]. */
private class SheetBefore11(private val sheet: SheetFile, private val lost: MutableSet<SheetLoss>) {
    private val items = ItemsBefore11(lost) { pin -> sheet.symbols[pin.first]?.let { unstacked(it) }?.get(pin.second) }

    /** The numbers that each pin taken apart has now. */
    private fun unstacked(symbol: LibrarySymbol): Map<String, List<String>> =
        symbol.pins.filter { it.hasEscapes }.associate { it.number to StackedPins.parse(it.number).expanded() }

    fun sheet(): SheetFile {
        val replaced = sheet.items.items.flatMap(items::item)
        val symbols = SymbolBefore11(lost)
        return sheet.copy(
            symbols = sheet.symbols.mapValues { symbols.symbol(it.value) },
            items = Table.of(replaced.map { if (it is Group) items.group(it) else it }),
        )
    }
}

/** Whether the number of the pin stands for many, and says so in a way that only KiCad 11 reads. */
internal val LibraryPin.hasEscapes: Boolean
    get() = '\\' in number && StackedPins.parse(number).let { it.isValid && it.count > 1 }

/** This with a pin for each number that only KiCad 11 reads right. */
internal fun LibrarySymbol.withPlainPins(): LibrarySymbol {
    var symbol = this
    while (true) {
        val index = symbol.items.indexOfFirst { it is LibraryPin && it.hasEscapes }
        symbol = symbol.withPinUnstacked(index) ?: return symbol
    }
}
