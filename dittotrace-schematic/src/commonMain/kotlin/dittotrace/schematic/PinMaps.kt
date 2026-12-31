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
