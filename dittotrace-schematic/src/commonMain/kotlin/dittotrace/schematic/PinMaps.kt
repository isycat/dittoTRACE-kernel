package dittotrace.schematic

import dittotrace.model.LibraryId

/** Which pad of a footprint a pin goes to, for pins that do not go to the pad of their own number. */
data class PinMap(val name: String, val pads: Map<String, String> = emptyMap())

/** A footprint a symbol is made for, and the name of the map of its pins to the pads. */
data class AssociatedFootprint(val footprint: LibraryId, val map: String = "")

/** Which map of its pins a placed symbol uses, and the pins it sends elsewhere than that map does. */
data class PinMapChoice(val mode: Mode = Mode.LIBRARY_DEFAULT, val map: String = "", val edits: Map<String, String> = emptyMap()) {
    enum class Mode { LIBRARY_DEFAULT, NAMED_MAP, IDENTITY, DELEGATE }

    companion object {
        val DEFAULT: PinMapChoice = PinMapChoice()
    }
}

/** The map of the pins of a symbol to the pads of [footprint] that a [choice] makes; null where pins go to pads of their own number. */
fun LibrarySymbol.pinMap(choice: PinMapChoice, footprint: LibraryId?): PinMap? {
    if (choice.mode == PinMapChoice.Mode.IDENTITY) return null
    val chosen = if (choice.mode == PinMapChoice.Mode.NAMED_MAP) pinMaps.find { it.name == choice.map } else null
    return chosen ?: footprints.find { it.footprint == footprint }?.let { made -> pinMaps.find { it.name == made.map } }
}

/** The pad that [number] goes to where the [choice] or the [map] that it makes says so. */
fun PinMapChoice.padOf(number: String, map: PinMap?): String? =
    if (mode == PinMapChoice.Mode.IDENTITY) null else edits[number] ?: map?.pads?.get(number)
