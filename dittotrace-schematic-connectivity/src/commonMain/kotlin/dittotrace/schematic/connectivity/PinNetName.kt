package dittotrace.schematic.connectivity

import dittotrace.model.EscapeFor
import dittotrace.model.Uuid
import dittotrace.model.escaped

/** What the symbol of a pin is called, without and with its unit. Both are empty where it has no place on the sheet. */
internal class PinOwner(val id: Uuid, val reference: String, val unitReference: String)

/** The name of a net that only pins are on, after one of them. It says so where the pin [isAlone]. */
internal fun netNameOf(pin: SymbolPin, owner: PinOwner, isAlone: Boolean): String {
    val start = if (isAlone) "unconnected-(" else "Net-("
    val pad = escaped(pin.pad, EscapeFor.NET_NAME)
    val name = pin.library.name
    return start + when {
        owner.reference.isEmpty() -> "${owner.id}-Pad${pin.pad}"
        owner.reference.endsWith('?') -> "${owner.reference}-${owner.id.hash32()}-Pad${pin.pad}"
        name.isEmpty() || name == pin.number -> "${owner.reference}-Pad$pad"
        else -> "${owner.unitReference}-${escaped(name, EscapeFor.NET_NAME)}" + if (isAlone || pin.sharesName) "-Pad$pad" else ""
    } + ")"
}

private const val SPREAD_UP = 6
private const val SPREAD_DOWN = 2

/** Eight digits that tell the id from others, the same that KiCad has in the names of nets. */
internal fun Uuid.hash32(): String {
    var hash = 0L
    for (word in longArrayOf(high, low)) {
        for (shift in LAST_BYTE downTo 0 step Byte.SIZE_BITS) {
            hash = hash xor ((word ushr shift and BYTE) + GOLDEN + (hash shl SPREAD_UP) + (hash ushr SPREAD_DOWN))
        }
    }
    return hash.toUInt().toString(HEX).padStart(HEX_DIGITS, '0')
}

private const val LAST_BYTE = 56
private const val BYTE = 0xFFL
private const val GOLDEN = 0x9E3779B9L
private const val HEX = 16
private const val HEX_DIGITS = 8
