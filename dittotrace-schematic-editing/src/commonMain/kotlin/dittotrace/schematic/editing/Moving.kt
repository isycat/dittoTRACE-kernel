package dittotrace.schematic.editing

import dittotrace.geometry.Point
import dittotrace.geometry.squaredDistanceTo
import dittotrace.model.Command
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.schematic.Group
import dittotrace.schematic.Line
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Sheet
import dittotrace.schematic.SheetPin
import dittotrace.schematic.SheetSide
import dittotrace.schematic.isWired
import dittotrace.schematic.moved
import dittotrace.schematic.on

/** How wires go along with what moves, and how far apart those side by side turn. */
data class WireMoves(val pull: WirePull = WirePull.SQUARE, val pitch: Int = PITCH) {
    private companion object {
        const val PITCH = 12700
    }
}

/** A change of the sheet in the file at [path] of a schematic. */
interface SheetCommand : Command<Schematic> {
    val path: String

    /** What the ids of new items follow from. */
    val seed: Uuid

    /** Changes [draft]. Gives why it cannot be done, or null. */
    fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused?

    override fun applyTo(design: Schematic): Outcome<Schematic> {
        val file = design.files[path] ?: return Outcome.Refused("There is no sheet $path")
        val draft = SheetDraft(file, seed)
        return edit(draft, design) ?: Outcome.Done(design.withFile(path, draft.done()))
    }
}

/** Says which of [handles] are not on the sheet, or null where all are. */
internal fun SheetDraft.missing(handles: Collection<Int>): Outcome.Refused? =
    handles.filter { find(it) == null }.ifEmpty { null }?.let { Outcome.Refused("Some items are not on the sheet", it) }

/** Says which of [handles] are not on the sheet or are locked, or null where all can be changed. */
internal fun SheetDraft.refusal(handles: Collection<Int>): Outcome.Refused? {
    missing(handles)?.let { return it }
    val locked = handles.filter { get(it).isLocked }
    return if (locked.isEmpty()) null else Outcome.Refused("Some items are locked", locked)
}

/** [handles] with all that is in the groups among them. */
internal fun SheetDraft.withMembers(handles: Set<Int>): Set<Int> {
    if (handles.none { find(it) is Group }) return handles
    val handleOf = HashMap<Uuid, Int>()
    file.items.forEach { handle, item -> handleOf[item.id] = handle }
    val all = LinkedHashSet<Int>()
    fun add(handle: Int) {
        if (all.add(handle)) (find(handle) as? Group)?.members?.mapNotNull(handleOf::get)?.forEach(::add)
    }
    handles.forEach(::add)
    return all
}

/**
 * Sets right what follows from items of [handles] being where they are now: wires under them other than those that went
 * along, dots, and lines in line.
 */
internal fun SheetDraft.settle(handles: Collection<Int>, wires: Set<Int> = emptySet()) {
    cutWiresUnder(handles, wires)
    addMissingJunctions(handles.filter { find(it) != null })
    tidy()
}

/** Moves each item of [moved] by what is given for it, and the points of [tugs]; [change] is done to the rest in between. */
internal fun SheetDraft.move(moved: Map<Int, Point>, tugs: List<Tug>, wires: WireMoves, change: SheetDraft.() -> Unit = {}) {
    val puller = if (wires.pull == WirePull.NONE) {
        null
    } else {
        WirePuller(this, moved, tugs, wires.pull == WirePull.SQUARE, wires.pitch)
    }
    if (puller == null) for ((handle, by) in moved) set(handle, get(handle).moved(by)) else puller.apply()
    change()
    val wiresAlong = puller?.touched.orEmpty()
    settle(wiresAlong + moved.keys + tugs.map { it.mover }, wiresAlong)
}

/** Moves each item of [moves] by what is given for it, and all that is in the groups among them with their group. */
data class MoveItems(override val path: String, val moves: Map<Int, Point>, override val seed: Uuid, val wires: WireMoves = WireMoves()) :
    SheetCommand {
    constructor(path: String, items: Set<Int>, by: Point, seed: Uuid, wires: WireMoves = WireMoves()) :
        this(path, items.associateWith { by }, seed, wires)

    override val name get() = "Move"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        val all = LinkedHashMap(moves)
        for ((handle, by) in moves) for (member in draft.withMembers(setOf(handle))) all.getOrPut(member) { by }
        draft.refusal(all.keys)?.let { return it }
        val moving = all.filterValues { it != Point.ZERO }
        if (moving.isNotEmpty()) draft.move(moving, emptyList(), wires)
        return null
    }
}

/** Moves ends of lines: the starts of [starts] and the ends of [ends]. */
data class MoveLineEnds(
    override val path: String,
    val starts: Set<Int>,
    val ends: Set<Int>,
    val by: Point,
    override val seed: Uuid,
    val wires: WireMoves = WireMoves(),
) : SheetCommand {
    override val name get() = "Move Line End"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        draft.refusal(starts + ends)?.let { return it }
        val others = (starts + ends).filter { draft[it] !is Line }
        if (others.isNotEmpty()) return Outcome.Refused("Only lines have ends", others)
        val (whole, parts) = (starts + ends).partition { it in starts && it in ends }
        fun tug(handle: Int) = (draft[handle] as Line).let { Tug(handle, if (handle in starts) it.start else it.end, by) }
        val (wired, drawn) = parts.partition { (draft[it] as Line).isWired && wires.pull != WirePull.NONE }
        draft.move(whole.associateWith { by }, wired.map(::tug), wires) {
            for (handle in drawn) {
                val line = get(handle) as Line
                set(handle, if (handle in starts) line.copy(start = line.start + by) else line.copy(end = line.end + by))
            }
        }
        return null
    }
}

/** Slides pins of a sheet along its edge. More than one on the same side keep their distances. */
data class MoveSheetPins(
    override val path: String,
    val sheet: Int,
    val pins: Set<Uuid>,
    val by: Point,
    override val seed: Uuid,
    val wires: WireMoves = WireMoves(),
) : SheetCommand {
    override val name get() = "Move Sheet Pin"

    override fun edit(draft: SheetDraft, schematic: Schematic): Outcome.Refused? {
        draft.refusal(listOf(sheet))?.let { return it }
        val before = draft[sheet] as? Sheet ?: return Outcome.Refused("Only sheets have pins", listOf(sheet))
        val after = before.withPinsMoved(pins, by)
        draft.moveSheetPins(sheet, after, wires)
        return null
    }
}

/** Puts [after] in place of a sheet that has the same pins elsewhere, with the wires at them. */
internal fun SheetDraft.moveSheetPins(handle: Int, after: Sheet, wires: WireMoves) {
    val places = after.pins.associate { it.id to it.at }
    val tugs = (get(handle) as Sheet).pins.mapNotNull { pin ->
        val by = places.getValue(pin.id) - pin.at
        if (by == Point.ZERO) null else Tug(handle, pin.at, by)
    }
    move(emptyMap(), tugs, wires) { set(handle, after) }
}

/** The way around a sheet from its upper left corner, clockwise. */
private class Edge(private val sheet: Sheet) {
    private val box = sheet.box
    private val round = 2 * (box.width + box.height)

    fun along(pin: SheetPin): Long = when (pin.side) {
        SheetSide.TOP -> pin.at.x.toLong() - box.left
        SheetSide.RIGHT -> box.width + pin.at.y - box.top
        SheetSide.BOTTOM -> box.width + box.height + box.right - pin.at.x
        SheetSide.LEFT -> 2 * box.width + box.height + box.bottom - pin.at.y
    }

    fun put(pin: SheetPin, along: Long): SheetPin {
        val way = if (round == 0L) 0 else along.mod(round)
        val (side, at) = when {
            way <= box.width -> SheetSide.TOP to Point(box.left + way.toInt(), box.top)
            way <= box.width + box.height -> SheetSide.RIGHT to Point(box.right, box.top + (way - box.width).toInt())
            way <= 2 * box.width + box.height -> SheetSide.BOTTOM to Point(box.right - (way - box.width - box.height).toInt(), box.bottom)
            else -> SheetSide.LEFT to Point(box.left, box.bottom - (way - 2 * box.width - box.height).toInt())
        }
        return pin.on(side).copy(at = at)
    }

    /** [pin] at the place on the edge that is nearest to [p]. */
    fun nearest(pin: SheetPin, p: Point): SheetPin {
        val inside = Point(p.x.coerceIn(box.left, box.right), p.y.coerceIn(box.top, box.bottom))
        val places = listOf(SheetSide.TOP, SheetSide.RIGHT, SheetSide.BOTTOM, SheetSide.LEFT).map { it to sheet.onEdge(inside, it) }
        val (side, at) = places.minBy { (_, place) -> place.squaredDistanceTo(p) }
        return pin.on(side).copy(at = at)
    }
}

/** The sheet with those of [pins] moved along its edge. */
internal fun Sheet.withPinsMoved(pins: Set<Uuid>, by: Point): Sheet {
    val edge = Edge(this)
    val moving = this.pins.filter { it.id in pins }
    val first = moving.firstOrNull() ?: return this
    val slide = edge.along(edge.nearest(first, first.at + by)) - edge.along(first)
    val isRow = moving.all { it.side == first.side }
    return copy(
        pins = this.pins.map { pin ->
            when {
                pin.id !in pins -> pin
                isRow -> edge.put(pin, edge.along(pin) + slide)
                else -> edge.nearest(pin, pin.at + by)
            }
        },
    )
}
