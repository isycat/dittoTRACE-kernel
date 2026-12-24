package dittotrace.schematic

import dittotrace.model.LibraryId

/** What a symbol, a sheet or an area is left out of. */
data class Attributes(
    val isExcludedFromSimulation: Boolean = false,
    val isExcludedFromParts: Boolean = false,
    val isExcludedFromBoard: Boolean = false,
    val isExcludedFromPositions: Boolean = false,
    val isNotFitted: Boolean = false,
) {
    /** What is left out where either this or [other] leaves it out. */
    operator fun plus(other: Attributes): Attributes = Attributes(
        isExcludedFromSimulation || other.isExcludedFromSimulation,
        isExcludedFromParts || other.isExcludedFromParts,
        isExcludedFromBoard || other.isExcludedFromBoard,
        isExcludedFromPositions || other.isExcludedFromPositions,
        isNotFitted || other.isNotFitted,
    )

    companion object {
        val NONE: Attributes = Attributes()
    }
}

/** How an item differs in one variant of the design. [attributes] are all of them; those like the item's own change nothing. */
data class Variant(
    val attributes: Attributes = Attributes.NONE,
    val fields: Map<String, String> = emptyMap(),
    val symbol: LibraryId? = null,
    val pinMap: PinMapChoice = PinMapChoice.DEFAULT,
) {
    fun differsFrom(own: Attributes): Boolean =
        attributes != own || fields.isNotEmpty() || symbol != null || pinMap != PinMapChoice.DEFAULT
}
