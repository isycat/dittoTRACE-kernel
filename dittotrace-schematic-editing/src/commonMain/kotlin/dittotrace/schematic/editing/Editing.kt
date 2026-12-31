package dittotrace.schematic.editing

import dittotrace.expressions.Surroundings
import dittotrace.geometry.Point
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.schematic.Group
import dittotrace.schematic.Junction
import dittotrace.schematic.Label
import dittotrace.schematic.Line
import dittotrace.schematic.NoConnect
import dittotrace.schematic.Note
import dittotrace.schematic.Picture
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.Symbol
import dittotrace.schematic.SymbolOrientation
import dittotrace.schematic.TextBox
import dittotrace.schematic.connectionPoints
import dittotrace.schematic.isWired
import dittotrace.schematic.moved
import dittotrace.schematic.turned
import dittotrace.schematic.view.SheetView

/** Where no time and no chance is known, as where texts are only measured. */
private object Nowhere : Surroundings {
    override fun now(): Long = 0

    override fun clockOffset(time: Long): Int = 0

    override fun random(): Double = 0.0
}

/** The first sheet that shows the file at [path]. */
internal fun Schematic.viewOf(path: String): SheetView? =
    hierarchy.places.find { it.file == path }?.let { place -> SheetView(place.path, Nowhere).also { it.update(this) } }

/** Puts new items on a sheet. Wires that pass both pins of one are cut, and dots are added where they are needed. */
data class AddItems(override val path: String, val items: List<SchematicItem>, override val seed: Uuid) : SheetCommand {
    override val name get() = "Add"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        draft.settle(items.map(draft::add))
        return null
    }
}

/** Puts other items in the place of those that have the handles of [items], as a change of their properties does. */
data class ChangeItems(override val path: String, val items: Map<Int, SchematicItem>, override val seed: Uuid) : SheetCommand {
    override val name get() = "Change"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        val missing = items.keys.filter { draft.find(it) == null }
        if (missing.isNotEmpty()) return Outcome.Refused("Some items are not on the sheet", missing)
        for ((handle, item) in items) draft[handle] = item
        draft.settle(items.keys)
        return null
    }
}

/** Draws wires or buses from point to point. */
data class DrawWire(override val path: String, val points: List<Point>, override val seed: Uuid, val kind: Line.Kind = Line.Kind.WIRE) :
    SheetCommand {
    override val name get() = if (kind == Line.Kind.BUS) "Draw Bus" else "Draw Wire"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        val lines = points.withoutTurningBack().zipWithNext { a, b -> draft.add(Line(draft.newId(), kind, a, b)) }
        if (lines.isEmpty()) return Outcome.Refused("The line has no length")
        for (p in lines.flatMap { draft.file.connectionPoints(draft[it]) }) draft.touch(p)
        draft.addMissingJunctions(lines)
        draft.tidy()
        return null
    }

    /** The way without points in the middle of a straight part, nor parts that go back on the one before. */
    private fun List<Point>.withoutTurningBack(): List<Point> {
        val way = ArrayList<Point>()
        for (p in this) {
            while (way.size > 1 && (way.last() - way[way.size - 2]).cross(p - way.last()) == 0L) way.removeLast()
            if (way.lastOrNull() != p) way += p
        }
        return way
    }
}

/** Takes items off a sheet, with all that is in the groups among them. */
data class DeleteItems(override val path: String, val items: Set<Int>, override val seed: Uuid) : SheetCommand {
    override val name get() = "Delete"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        val all = draft.withMembers(items)
        draft.refusal(all)?.let { return it }
        val dots = all.mapNotNull { (draft[it] as? Junction)?.at }
        for (handle in all) draft.remove(handle)
        for (p in dots) draft.joinStraight(p)
        draft.tidy()
        return null
    }
}

/** Makes one line of each two that go on in each other at [p], as when the dot there goes that kept them apart. */
private fun SheetDraft.joinStraight(p: Point) {
    val ends = connectedAt(p).filter { get(it) is Line }
    for (first in ends) {
        for (second in ends) {
            val joined = (if (second > first) joinedAt(p, first, second) else null) ?: continue
            remove(second)
            set(first, joined)
        }
    }
}

private fun SheetDraft.joinedAt(p: Point, first: Int, second: Int): Line? {
    val line = find(first) as? Line ?: return null
    val other = find(second) as? Line ?: return null
    return line.joined(other)?.takeIf { !it.hasEnd(p) }
}

/** Turns or mirrors items about [center]. Fields that were placed beside a symbol are placed there again. */
data class TurnItems(
    override val path: String,
    val items: Set<Int>,
    val by: SymbolOrientation,
    val center: Point,
    override val seed: Uuid,
    val placing: FieldPlacing = FieldPlacing(),
) : SheetCommand {
    override val name get() = if (by.isMirrored) "Mirror" else "Rotate"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        val all = draft.withMembers(items)
        draft.refusal(all)?.let { return it }
        val view by lazy(LazyThreadSafetyMode.NONE) { schematic.viewOf(path) }
        for (handle in all) {
            val item = draft[handle]
            val turned = item.turned(by, center, schematic.settings.style)
            draft[handle] = when {
                turned is Symbol && by.isMirrored -> turned.copy(areFieldsAutoplaced = false)
                turned is Symbol && turned.areFieldsAutoplaced -> view?.withFieldsPlaced(turned, placing) ?: turned
                else -> turned
            }
            if (item is Sheet) item.pins.zip((turned as Sheet).pins) { before, after -> draft.moveCross(before.at, after.at, all) }
        }
        draft.settle(all)
        return null
    }
}

/** Takes the cross on a pin of a sheet along with it. */
internal fun SheetDraft.moveCross(from: Point, to: Point, moved: Set<Int>) {
    if (from == to) return
    for (handle in connectedAt(from)) {
        val cross = get(handle) as? NoConnect ?: continue
        if (handle !in moved) set(handle, cross.copy(at = to))
    }
}

/** Places the fields of symbols, sheets and labels anew, those of symbols clear of what else is there. */
data class PlaceFields(
    override val path: String,
    val items: Set<Int>,
    override val seed: Uuid,
    val placing: FieldPlacing = FieldPlacing(),
) : SheetCommand {
    override val name get() = "Autoplace Fields"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        draft.refusal(items)?.let { return it }
        val view = schematic.viewOf(path) ?: return Outcome.Refused("No sheet shows $path")
        for (handle in items) {
            draft[handle] = when (val item = draft[handle]) {
                is Symbol -> view.withFieldsPlaced(item, placing, avoiding = true)
                is Sheet -> view.withFieldsPlaced(item)
                is Label -> view.withFieldsPlaced(item)
                else -> item
            }
        }
        return null
    }
}

/** Breaks the wires and buses that pass [at], so that their parts can be moved apart. */
data class BreakWires(override val path: String, val at: Point, override val seed: Uuid) : SheetCommand {
    override val name get() = "Break Wire"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? =
        if (draft.breakLinesAt(at).isEmpty()) Outcome.Refused("No wire passes the point") else null
}

/** Puts items into a new group, out of those they were in. */
data class GroupItems(override val path: String, val items: Set<Int>, override val seed: Uuid, val title: String = "") : SheetCommand {
    override val name get() = "Group"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        draft.refusal(items)?.let { return it }
        if (items.isEmpty()) return Outcome.Refused("There is nothing to group")
        val members = items.map { draft[it].id }.toSet()
        for (member in members) draft.leaveGroup(member)
        draft.add(Group(draft.newId(), title, members))
        return null
    }
}

/** Takes groups apart. What was in them stays, in the group around them where there is one. */
data class UngroupItems(override val path: String, val groups: Set<Int>, override val seed: Uuid) : SheetCommand {
    override val name get() = "Ungroup"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        draft.refusal(groups)?.let { return it }
        val others = groups.filter { draft[it] !is Group }
        if (others.isNotEmpty()) return Outcome.Refused("Only groups can be taken apart", others)
        for (handle in groups) {
            val group = draft[handle] as Group
            for (member in group.members) draft.joinGroup(member, group.id)
            draft.remove(handle)
        }
        return null
    }
}

/** Gives the first of [items] the place of the second, the second that of the third, and the last that of the first. */
data class SwapItems(override val path: String, val items: List<Int>, override val seed: Uuid) : SheetCommand {
    override val name get() = "Swap"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        draft.refusal(items)?.let { return it }
        val before = items.map(draft::get)
        val without = items.filterIndexed { i, _ -> before[i].place == null }
        if (without.isNotEmpty()) return Outcome.Refused("Some items have no place of their own", without)
        items.forEachIndexed { i, handle ->
            val item = before[i]
            val other = before[(i + 1) % items.size]
            val isTurned = item is Symbol && other is Symbol && item.source == other.source && item.orientation != other.orientation
            val turned = if (isTurned) {
                val by = SymbolOrientation.entries.first { item.orientation + it == other.orientation }
                item.turned(by, item.at, schematic.settings.style)
            } else {
                item
            }
            val moved = turned.moved(other.place!! - item.place!!)
            if (moved is Sheet) (item as Sheet).pins.zip(moved.pins) { a, b -> draft.moveCross(a.at, b.at, items.toSet()) }
            draft[handle] =
                if (moved is Label && other is Label) moved.copy(content = moved.content.copy(format = other.content.format)) else moved
        }
        draft.settle(items)
        return null
    }

    private val SchematicItem.place: Point? get() = when (this) {
        is Symbol -> at
        is Sheet -> at
        is Label -> at
        is Note -> at
        is Picture -> at
        is TextBox -> box.start
        else -> null
    }
}

/** Takes the pins off a sheet that no hierarchical label of the file it shows is called as. */
data class RemoveUnusedPins(override val path: String, val item: Int, override val seed: Uuid) : SheetCommand {
    override val name get() = "Cleanup Sheet Pins"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        val sheet = draft.find(item) as? Sheet ?: return Outcome.Refused("The item is not a sheet", listOf(item))
        val file = schematic.files[schematic.settings.pathOf(sheet.fileName, path)] ?: return Outcome.Refused("The sheet has no file")
        val names = file.items.items.filterIsInstance<Label>().filter { it.kind == Label.Kind.HIERARCHICAL }
            .mapTo(HashSet()) { it.text.lowercase() }
        draft[item] = sheet.copy(pins = sheet.pins.filter { it.content.text.lowercase() in names })
        return null
    }
}
