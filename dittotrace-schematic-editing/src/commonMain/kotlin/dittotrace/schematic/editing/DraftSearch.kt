package dittotrace.schematic.editing

import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.schematic.Group
import dittotrace.schematic.Line
import dittotrace.schematic.connectionBox
import dittotrace.schematic.isConnectedAt
import dittotrace.schematic.isWired

/** The items that can be connected whose points span a box that meets [box], in the order they came to the sheet. */
fun SheetDraft.near(box: Box): List<Int> {
    val found = ArrayList<Int>()
    places.forEach(box) { found += it }
    found.sort()
    return found
}

fun SheetDraft.near(p: Point): List<Int> = near(Box(p.x, p.y, p.x, p.y))

/** What is connected at [p], not lines that pass it. */
fun SheetDraft.connectedAt(p: Point): List<Int> = near(p).filter { file.isConnectedAt(items[it], p) }

/** The wires and buses that meet [box]. */
fun SheetDraft.linesNear(box: Box): List<Int> = near(box).filter { (items[it] as? Line)?.isWired == true }

fun SheetDraft.touchAll() {
    places.forEach { handle -> changed += file.connectionBox(items[handle]) }
}

/** The group that [item] is in itself. */
fun SheetDraft.groupOf(item: Uuid): Group? = groupOf[item]?.let { items[it] as Group }

/** Puts [item] into the group of [other], where that is in one. */
fun SheetDraft.joinGroup(item: Uuid, other: Uuid) {
    val handle = groupOf[other] ?: return
    val group = items[handle] as Group
    items[handle] = group.copy(members = group.members + item)
    groupOf[item] = handle
}

/** Takes [item] out of its group, and the group away where nothing else is in it. */
fun SheetDraft.leaveGroup(item: Uuid) {
    val inside = groupOf.remove(item) ?: return
    val group = items.find(inside) as Group? ?: return
    if (group.members.size > 1) items[inside] = group.copy(members = group.members - item) else remove(inside)
}
