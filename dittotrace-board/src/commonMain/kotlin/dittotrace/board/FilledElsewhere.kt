package dittotrace.board

import dittotrace.model.Uuid

/**
 * This board with the copper of its areas, and the rings that go with it, as [filled] has them, which is the same board and was filled in
 * another program. Things go by their ids, as the two can have them in other orders. All else stays the very same.
 */
fun Board.withCopperOf(filled: Board): Board = edited {
    filled.items.forEach { _, other ->
        val handle = handles[other.id] ?: return@forEach
        when (val item = this[handle]) {
            is Zone -> if (other is Zone) this[handle] = item.withCopperOf(other)
            is Via -> if (other is Via && item.zoneLayers != other.zoneLayers) this[handle] = item.copy(zoneLayers = other.zoneLayers)
            is Footprint -> if (other is Footprint) item.withRingsOf(other).let { if (it !== item) this[handle] = it }
            else -> Unit
        }
    }
}

/** The pieces that are as they were stay the same, with what is known of them. */
private fun Zone.withCopperOf(other: Zone): Zone = copy(
    fills = other.fills.mapValues { (layer, fill) ->
        fills[layer]?.next(fill.polygons, fill.islands) ?: fill
    },
    isFilled = other.isFilled,
)

private fun Footprint.withRingsOf(other: Footprint): Footprint {
    val rings: Map<Uuid, Pad> = other.pads.associateBy { it.id }
    val changed = pads.map { pad ->
        val layers = (rings[pad.id] ?: pad).zoneLayers
        if (layers == pad.zoneLayers) pad else pad.copy(zoneLayers = layers)
    }
    return if (changed.indices.all { changed[it] === pads[it] }) this else copy(pads = changed)
}
