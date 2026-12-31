package dittotrace.schematic.files

import dittotrace.files.KicadReader
import dittotrace.files.Word
import dittotrace.files.lists
import dittotrace.files.oneOf
import dittotrace.files.onlyText
import dittotrace.files.text
import dittotrace.files.unexpected
import dittotrace.model.LibraryId
import dittotrace.schematic.AssociatedFootprint
import dittotrace.schematic.PinMap
import dittotrace.schematic.PinMapChoice
import dittotrace.syntax.SyntaxWriter
import dittotrace.syntax.list

private val MODES = mapOf(
    Word.LIBRARY_DEFAULT to PinMapChoice.Mode.LIBRARY_DEFAULT,
    Word.NAMED_MAP to PinMapChoice.Mode.NAMED_MAP,
    Word.IDENTITY to PinMapChoice.Mode.IDENTITY,
    Word.DELEGATE to PinMapChoice.Mode.DELEGATE,
)

internal fun KicadReader.pinMapChoice(): PinMapChoice {
    var mode = PinMapChoice.Mode.LIBRARY_DEFAULT
    var map = ""
    val edits = linkedMapOf<String, String>()
    lists {
        when (it) {
            Word.MODE -> {
                mode = oneOf(MODES)
                close()
            }
            Word.MAP -> map = onlyText()
            Word.EDIT -> edits[text()] = onlyText()
            else -> unexpected()
        }
    }
    return PinMapChoice(mode, map, edits)
}

internal fun SyntaxWriter.pinMapChoice(choice: PinMapChoice) {
    if (choice.mode == PinMapChoice.Mode.LIBRARY_DEFAULT && choice.edits.isEmpty()) return
    list("pin_map_override") {
        list("mode") { word(choice.mode.name.lowercase()) }
        if (choice.mode == PinMapChoice.Mode.NAMED_MAP && choice.map.isNotEmpty()) text("map", choice.map)
        for ((pin, pad) in choice.edits) {
            list("edit") {
                string(pin)
                string(pad)
            }
        }
    }
}

internal fun KicadReader.associatedFootprints(): List<AssociatedFootprint> {
    val found = mutableListOf<AssociatedFootprint>()
    lists { item ->
        if (item != Word.FOOTPRINT) unexpected()
        val footprint = LibraryId.parse(text()) ?: LibraryId.NONE
        var map = ""
        lists { if (it == Word.MAP) map = onlyText() else unexpected() }
        found += AssociatedFootprint(footprint, map)
    }
    return found
}

/** Reads the maps of a symbol's pins. A second one of a name takes the place of the first. */
internal fun KicadReader.pinMaps(): List<PinMap> {
    val found = linkedMapOf<String, PinMap>()
    lists { item ->
        if (item != Word.PIN_MAP) unexpected()
        val name = text()
        val pads = linkedMapOf<String, String>()
        lists { if (it == Word.ENTRY) pads[text()] = onlyText() else unexpected() }
        found[name] = PinMap(name, pads)
    }
    return found.values.toList()
}

internal fun SyntaxWriter.pinMaps(footprints: List<AssociatedFootprint>, maps: List<PinMap>) {
    if (footprints.isNotEmpty()) {
        list("associated_footprints") {
            for (item in footprints) {
                list("footprint") {
                    string(item.footprint.toString())
                    if (item.map.isNotEmpty()) text("map", item.map)
                }
            }
        }
    }
    if (maps.isEmpty()) return
    list("pin_maps") {
        for (map in maps) {
            list("pin_map") {
                string(map.name)
                for ((pin, pad) in map.pads) {
                    list("entry") {
                        string(pin)
                        string(pad)
                    }
                }
            }
        }
    }
}
