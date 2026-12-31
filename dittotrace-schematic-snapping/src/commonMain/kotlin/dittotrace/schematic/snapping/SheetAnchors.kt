package dittotrace.schematic.snapping

import dittotrace.geometry.Point
import dittotrace.geometry.Segment
import dittotrace.geometry.corners
import dittotrace.model.Uuid
import dittotrace.schematic.BusEntry
import dittotrace.schematic.Drawing
import dittotrace.schematic.Group
import dittotrace.schematic.Junction
import dittotrace.schematic.Label
import dittotrace.schematic.Line
import dittotrace.schematic.NoConnect
import dittotrace.schematic.Note
import dittotrace.schematic.Picture
import dittotrace.schematic.RuleArea
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetFile
import dittotrace.schematic.Symbol
import dittotrace.schematic.TextBox
import dittotrace.schematic.TextTable
import dittotrace.schematic.connectionPoints
import dittotrace.snapping.ItemAnchor
import dittotrace.snapping.ItemAnchor.Companion.centerOf
import dittotrace.snapping.ItemAnchor.Companion.corner
import dittotrace.snapping.ItemAnchor.Companion.end
import dittotrace.snapping.ItemAnchor.Companion.middle
import dittotrace.snapping.ItemAnchor.Companion.origin
import dittotrace.snapping.anchors
import dittotrace.snapping.quadAnchors

/** The kinds of items that can each have a grid of their own. */
enum class GridUse {
    /** Symbols, sheets and labels, whose pins wires are drawn to. */
    CONNECTED,
    WIRES,
    TEXTS,
    GRAPHICS,
}

/** The grids that the items of [handles] are to stay on, with those of the members of groups. */
fun SheetFile.gridUses(handles: Collection<Int>): Set<GridUse> = withMembers(handles).mapNotNullTo(HashSet()) { handle ->
    when (val item = items[handle]) {
        is Symbol, is Sheet, is Label, is NoConnect, is RuleArea -> GridUse.CONNECTED
        is Junction, is BusEntry -> GridUse.WIRES
        is Line -> if (item.kind == Line.Kind.NOTE) GridUse.GRAPHICS else GridUse.WIRES
        is Note -> GridUse.TEXTS
        is Drawing, is TextBox, is TextTable, is Picture -> GridUse.GRAPHICS
        is Group -> null
    }
}

/** The items of [handles] and all members of the groups among them. */
internal fun SheetFile.withMembers(handles: Collection<Int>): Set<Int> {
    val all = LinkedHashSet(handles)
    if (all.none { items.find(it) is Group }) return all
    val handleOf = HashMap<Uuid, Int>()
    items.forEach { handle, item -> handleOf[item.id] = handle }
    val waiting = ArrayDeque(all)
    while (waiting.isNotEmpty()) {
        val members = (items.find(waiting.removeFirst()) as? Group)?.members.orEmpty()
        members.mapNotNull(handleOf::get).filterTo(waiting, all::add)
    }
    return all
}

/** Whether wires can be connected to the item. */
internal val SchematicItem.isConnectable: Boolean get() = when (this) {
    is Symbol, is Sheet, is Label, is NoConnect, is Junction, is BusEntry -> true
    is Line -> kind != Line.Kind.NOTE
    else -> false
}

/** The points of an item of this sheet for a cursor at [near]. */
internal fun SheetFile.anchors(item: SchematicItem, near: Point): List<ItemAnchor> = when (item) {
    is Symbol -> listOf(centerOf(item.at)) + connectionPoints(item).map(::corner)
    is Sheet -> listOf(centerOf(item.at)) + connectionPoints(item).map(::corner)
    is Line -> listOf(end(item.start), end(item.end), middle(Segment(item.start, item.end).center).copy(isTarget = !item.isConnectable))
    is Drawing -> item.graphic.figure.anchors(near)
    is RuleArea -> item.outline.anchors(near)
    is TextBox -> quadAnchors(item.box.box.corners().toList())
    is TextTable -> quadAnchors(item.box.corners().toList())
    is Note -> listOf(centerOf(item.at))
    is Picture -> listOf(origin(item.at))
    is Group -> emptyList()
    is Junction, is NoConnect, is BusEntry, is Label -> connectionPoints(item).map(::corner)
}
