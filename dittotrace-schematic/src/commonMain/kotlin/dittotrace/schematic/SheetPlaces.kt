package dittotrace.schematic

import dittotrace.geometry.Box
import dittotrace.geometry.BoxTree
import dittotrace.geometry.Point
import kotlin.concurrent.Volatile

/** Where the items of a sheet that can be connected are, by handle, and which of its items are groups. */
class SheetPlaces(internal val file: SheetFile, val connections: BoxTree, val groups: Set<Int>)

/** The last places worked out for a sheet or an earlier state of it. Those of the next state start from them. */
class LastPlaces internal constructor() {
    @Volatile
    private var last: SheetPlaces? = null

    internal fun keep(places: SheetPlaces) {
        last = places
    }

    internal fun of(file: SheetFile): SheetPlaces {
        val known = last
        if (known != null && known.file.items === file.items && known.file.symbols === file.symbols) return known
        return (if (known != null && known.file.symbols == file.symbols) known.movedOn(file) else all(file)).also(::keep)
    }

    private fun SheetPlaces.movedOn(next: SheetFile): SheetPlaces {
        var tree = connections
        val groups = groups.toMutableSet()
        next.items.changesSince(file.items) { handle, before, after ->
            before?.let(file::connectionBox)?.let { if (!it.isEmpty) tree = tree.without(handle, it) }
            after?.let(next::connectionBox)?.let { if (!it.isEmpty) tree = tree.with(handle, it) }
            if (after is Group) groups += handle else groups -= handle
        }
        return SheetPlaces(next, tree, groups)
    }

    private fun all(file: SheetFile): SheetPlaces {
        val boxes = ArrayList<Box>()
        val handles = ArrayList<Int>()
        val groups = HashSet<Int>()
        file.items.forEach { handle, item ->
            if (item is Group) groups += handle
            val box = file.connectionBox(item)
            if (!box.isEmpty) {
                boxes += box
                handles += handle
            }
        }
        return SheetPlaces(file, BoxTree.of(boxes, handles.toIntArray()), groups)
    }

    /** Which places are known says nothing about the sheet. */
    override fun equals(other: Any?): Boolean = other is LastPlaces

    override fun hashCode(): Int = 0
}

val Line.isWired: Boolean get() = kind != Line.Kind.NOTE

/** The pins of its library symbol that a placed symbol has in its unit and body style. */
fun SheetFile.pinsOf(symbol: Symbol): List<LibraryPin> =
    librarySymbol(symbol)?.items(symbol.unit, symbol.bodyStyle)?.filterIsInstance<LibraryPin>().orEmpty()

/** The points at which [item] can be connected. A line is also connected where another ends on it. */
fun SheetFile.connectionPoints(item: SchematicItem): List<Point> = when (item) {
    is Line -> if (item.isWired) listOf(item.start, item.end) else emptyList()
    is Junction -> listOf(item.at)
    is NoConnect -> listOf(item.at)
    is BusEntry -> listOf(item.at, item.end)
    is Label -> listOf(item.at)
    is Sheet -> item.pins.map { it.at }
    is Symbol -> pinsOf(item).map { item.placed(it.at) }
    else -> emptyList()
}

/** The box of all points of [item] that can be connected, empty where it has none. */
fun SheetFile.connectionBox(item: SchematicItem): Box = connectionPoints(item).fold(Box.EMPTY) { box, p -> box.merged(p) }

/** Whether something else that has [p] for one of its points is connected to [item] there. */
fun SheetFile.isConnectedAt(item: SchematicItem, p: Point): Boolean = when (item) {
    is Line -> item.isWired && (item.start == p || item.end == p)
    is Symbol -> pinsOf(item).any { it.type != PinType.NO_CONNECT && item.placed(it.at) == p }
    else -> p in connectionPoints(item)
}
