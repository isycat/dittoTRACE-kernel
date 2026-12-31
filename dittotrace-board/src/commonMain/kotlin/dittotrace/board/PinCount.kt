package dittotrace.board

import dittotrace.model.LayerSet

/**
 * How many pins of a symbol this footprint has pads for. A pad with a number like 12, B7 or AA3 is one, a pad for two pins like
 * A1_B12 is two, and one with any other name, like MP, is none.
 */
val Footprint.pinCount: Int get() = pads.mapTo(HashSet()) { it.number }.sumOf { number ->
    val parts = number.split('_')
    if (parts.size <= 2 && parts.all(::isPinNumber)) parts.size else 0
}

private fun isPinNumber(text: String): Boolean {
    val digits = text.dropWhile(Char::isLetter)
    return text.length - digits.length <= 2 && digits.isNotEmpty() && digits.all { it in '0'..'9' }
}

/** This footprint with plated holes on all layers of the [copper] of a board, where it has no layers of its own. */
fun Footprint.fittedTo(copper: LayerSet): Footprint = if (stackup != null) {
    this
} else {
    copy(
        pads = pads.map { if (it.kind == Pad.Kind.PLATED_HOLE) it.copy(layers = it.layers or copper) else it },
    )
}
