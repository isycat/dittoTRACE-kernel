package dittotrace.board.rules

import dittotrace.board.AlignmentTarget
import dittotrace.board.Barcode
import dittotrace.board.BoardItem
import dittotrace.board.BoardPicture
import dittotrace.board.BoardShape
import dittotrace.board.BoardTable
import dittotrace.board.BoardText
import dittotrace.board.BoardTextBox
import dittotrace.board.Constraint
import dittotrace.board.Dimension
import dittotrace.board.DrillMap
import dittotrace.board.Footprint
import dittotrace.board.GeneratedTable
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.ItemKey
import dittotrace.board.LocalGrid
import dittotrace.board.Pad
import dittotrace.board.ReferencePoint
import dittotrace.board.Track
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.board.view.PlacedItem

/** The kinds of items that rules tell apart, by the [label] rules have for them. */
internal enum class ItemKind(val label: String) {
    FOOTPRINT("Footprint"),
    PAD("Pad"),
    TRACK("Track"),
    VIA("Via"),
    ZONE("Zone"),
    SHAPE("Graphic"),
    TEXT("Text"),
    FIELD("Text"),
    TEXT_BOX("Text Box"),
    TABLE("Table"),
    DIMENSION("Dimension"),
    BARCODE("Barcode"),
    PICTURE("Reference Image"),
    TARGET("Target"),
    POINT("Point"),
    GRID("Grid"),
    GENERATED_TABLE("Drill Chart"),
    DRILL_MAP("Drill Map"),
    GROUP("Group"),
    GENERATOR("Generator"),
    CONSTRAINT("Constraint"),
}

internal val PlacedItem.kind: ItemKind get() = when (val item = item) {
    is Footprint -> ItemKind.FOOTPRINT
    is Pad -> ItemKind.PAD
    is Track -> ItemKind.TRACK
    is Via -> ItemKind.VIA
    is Zone -> ItemKind.ZONE
    is BoardText -> if (key.part == ItemKey.Part.FIELD) ItemKind.FIELD else ItemKind.TEXT
    else -> item.drawingKind
}

private val BoardItem.drawingKind: ItemKind get() = when (this) {
    is BoardShape -> ItemKind.SHAPE
    is BoardTextBox -> ItemKind.TEXT_BOX
    is BoardTable -> ItemKind.TABLE
    is Dimension -> ItemKind.DIMENSION
    is Barcode -> ItemKind.BARCODE
    is BoardPicture -> ItemKind.PICTURE
    is AlignmentTarget -> ItemKind.TARGET
    is ReferencePoint -> ItemKind.POINT
    is LocalGrid -> ItemKind.GRID
    is GeneratedTable -> ItemKind.GENERATED_TABLE
    is DrillMap -> ItemKind.DRILL_MAP
    is Generator -> ItemKind.GENERATOR
    is Constraint -> ItemKind.CONSTRAINT
    else -> ItemKind.GROUP
}

/** What rules call the kind of an item. Teardrops count as the tracks they belong to. */
internal val PlacedItem.typeName: String get() {
    val item = item
    return when {
        item is Zone && item.teardrop != null -> ItemKind.TRACK.label
        item is Dimension && item.kind is Dimension.Leader -> "Leader"
        else -> kind.label
    }
}

/** Reads something of an item, for rules that ask about it. */
internal fun interface PropertyReader {
    fun read(item: PlacedItem, facts: BoardFacts): RuleValue
}

/** Something that some kinds of items have. */
internal class RuleProperty {
    private val readers = arrayOfNulls<PropertyReader>(ItemKind.entries.size)

    /** Whether it depends on where an item is. */
    var isPlace: Boolean = false
        private set

    fun add(kind: ItemKind, isPlace: Boolean, reader: PropertyReader) {
        readers[kind.ordinal] = reader
        this.isPlace = this.isPlace || isPlace
    }

    /** What [item] has, or where its kind has nothing of the name what its footprint has. */
    fun read(item: PlacedItem, facts: BoardFacts): RuleValue {
        readers[item.kind.ordinal]?.let { return it.read(item, facts) }
        val parent = item.parent ?: return RuleValue.Missing
        return readers[ItemKind.FOOTPRINT.ordinal]?.read(parent, facts) ?: RuleValue.Missing
    }

    companion object {
        /** The property that rules call [name], where a `_` stands for a space. */
        fun find(name: String): RuleProperty? = PROPERTIES[keyOf(name)]

        private fun keyOf(name: String): String = when (val key = name.replace('_', ' ').lowercase()) {
            "origin x" -> "start x"
            "origin y" -> "start y"
            else -> key
        }

        private val PROPERTIES: Map<String, RuleProperty> by lazy {
            HashMap<String, RuleProperty>().also { all ->
                val list = PropertyList { kind, name, isPlace, reader ->
                    all.getOrPut(keyOf(name)) { RuleProperty() }.add(kind, isPlace, reader)
                }
                list.addCommon()
                list.addFootprints()
                list.addPads()
                list.addTracks()
                list.addVias()
                list.addZones()
                list.addShapes()
                list.addTexts()
                list.addDimensions()
                list.addOthers()
                // A text for some items and a number for others, so no rule can compare it.
                all.remove("shape")
            }
        }
    }
}
