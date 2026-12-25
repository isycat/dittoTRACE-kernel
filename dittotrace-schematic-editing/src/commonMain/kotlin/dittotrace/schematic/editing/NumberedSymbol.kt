package dittotrace.schematic.editing

import dittotrace.model.Uuid
import dittotrace.model.UuidPath
import dittotrace.schematic.FieldKind
import dittotrace.schematic.PlacedSymbol
import dittotrace.schematic.PlacedSymbols
import dittotrace.schematic.hasDifferentUnits
import dittotrace.schematic.partSuffix

/** One item of one file, wherever it is shown. */
internal data class SymbolKey(val file: String, val id: Uuid)

/** A symbol in its place while numbers are given: its reference in parts. */
internal class NumberedSymbol(val placed: PlacedSymbol, symbols: PlacedSymbols) {
    private val drawn = symbols.drawn(placed)
    val key = SymbolKey(placed.place.file.orEmpty(), placed.symbol.id)
    val hasUnits = (drawn?.unitCount ?: 1) > 1
    val unit = placed.unit
    val part = Part(placed.symbol.source, placed.symbol.field(FieldKind.VALUE)?.text.orEmpty())
    val sheetNumber = placed.place.page.toIntOrNull() ?: placed.place.number

    /** What its reference ends in here. */
    val suffix = symbols.partSuffix(placed)

    /** Whether its copies on other sheets that show its file have the same reference, but for the suffix. */
    val isShared = !symbols.hasDifferentUnits(placed.symbol)

    val base = placed.baseReference
    val prefix = base.removeSuffix("?").trimEnd { it in '0'..'9' }

    /** The digits of the number, as they are written. */
    var digits = if (base.endsWith('?')) "" else base.substring(prefix.length)
        private set

    val number: Int? get() = digits.toIntOrNull()
    val reference: String get() = prefix + digits

    /** Whether it is still to get a number. Text that is all digits is a name. */
    var isNew = digits.isEmpty()

    /** Its turn among those that get numbers. */
    var turn = -1

    val isPseudo: Boolean get() = isPower || base.startsWith('#')
    private val isPower = drawn?.isPower == true

    /** The same for all copies that share a reference. */
    val sharedKey: Pair<SymbolKey, UuidPath?> get() = key to if (isShared) null else placed.place.path

    /** The digits of [number] for this symbol: those of power symbols start with a zero. */
    fun digitsOf(number: Int): String = if (isPower) "0$number" else "$number"

    fun give(digits: String) {
        this.digits = digits
        isNew = false
    }
}
