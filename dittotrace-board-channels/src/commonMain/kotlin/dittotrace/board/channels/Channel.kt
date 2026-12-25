package dittotrace.board.channels

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Conductor
import dittotrace.board.Constraint
import dittotrace.board.Footprint
import dittotrace.board.Generator
import dittotrace.board.Group
import dittotrace.board.ItemKey
import dittotrace.board.NetItem
import dittotrace.board.RuleArea
import dittotrace.board.Zone
import dittotrace.board.rules.RuleCondition
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.PlacedItem
import dittotrace.drawing.isPickedBy
import dittotrace.geometry.ErrorSide
import dittotrace.geometry.Polygon
import dittotrace.geometry.PolygonSet
import dittotrace.geometry.Polyline
import dittotrace.geometry.subtract
import dittotrace.model.LayerSet

/** A part of a board that others are like: some footprints, and an area with the routing and the drawings between them. */
class Channel internal constructor(
    internal val on: ChannelBoard,
    /** The handles of the footprints. */
    val parts: Set<Int>,
    val outline: Polyline,
    val layers: LayerSet = LayerSet.ALL_COPPER,
    /** The handle of the rule area that places the footprints, where there is one. */
    val area: Int? = null,
    /** The handle of the group that everything in the channel is in or gets into. */
    val group: Int? = null,
    /** What belongs to the channel wherever it is; null where only the outline tells. */
    internal val chosen: Set<Int>? = null,
    /** Whether what is in the outline belongs to the channel. */
    internal val takesInside: Boolean = true,
) {
    private val board: Board get() = on.board
    internal val rule: RuleArea? get() = area?.let { (board.items[it] as Zone).rule }

    val name: String get() = area?.let { (board.items[it] as Zone).name } ?: group?.let { (board.items[it] as Group).name }.orEmpty()

    /** The group of a channel that is linked and keeps its items in one. Then the group tells what belongs to it. */
    internal val linkedGroup: Int? get() = area.takeIf { rule?.repetition?.options?.groupsItems == true }
        ?.let(on::holder)?.takeIf { board.items[it] is Group }

    /** The nets that only the channel is on, but for one footprint outside at most. */
    internal fun ownNets(): Set<Int> = on.nets(parts).filterTo(HashSet()) { net ->
        on.owners.getValue(net).size > 1 &&
            on.isOwnNet(net, parts)
    }

    /** What is neither a footprint nor routing: drawings and zones. */
    internal fun others(): Set<Int> {
        val held = chosen ?: linkedGroup?.let(on::contents) ?: group.takeIf { area == null }?.let(on::contents)
        val found = held.orEmpty().filterTo(LinkedHashSet()) { it != area && board.items[it].isOther }
        if (!takesInside || (held != null && chosen == null)) return found
        forEachInside { item ->
            val own = item.item
            val isLoose = chosen == null || (if (own is Zone) own.rule == null else on.holder(item.key.handle) == null)
            if (own.isOther && isLoose) found += item.key.handle
        }
        return found
    }

    /** Tracks, vias and other copper drawings, but for those that a generator makes. */
    internal fun wiring(): Set<Int> {
        val held = chosen ?: linkedGroup?.let(on::contents)
        val found = held.orEmpty().filterTo(LinkedHashSet()) { board.items[it].isWiring && !on.isMade(it) }
        if (!takesInside || (held != null && chosen == null)) return found
        forEachInside { item -> if (item.item.isWiring && !on.isMade(item.key.handle)) found += item.key.handle }
        return found
    }

    /** The wiring on [nets], and unless only what is inside counts, with the tracks that go on from it across the outline. */
    internal fun wiring(nets: Set<Int>, isInsideOnly: Boolean): Set<Int> {
        val inside = wiring().filterTo(LinkedHashSet()) { (board.items[it] as NetItem).net in nets }
        if (isInsideOnly || linkedGroup != null) return inside
        val all = LinkedHashSet(inside)
        val connectivity = on.facts.connectivity.value
        for (handle in inside) {
            for (node in connectivity.nodesOfItem(handle)) {
                for (next in connectivity.neighbours(node)) {
                    val other = next.key.handle
                    val item = board.items[other]
                    if (item is Conductor && item.net == node.net && !on.isMade(other)) all += other
                }
            }
        }
        return all
    }

    /** The generators in the channel. By the outline those are the tuning patterns that touch it. */
    internal fun generators(): Set<Int> {
        val held = chosen ?: linkedGroup?.let(on::contents) ?: group.takeIf { area == null }?.let(on::contents)
        if (held != null) return held.filterTo(LinkedHashSet()) { board.items[it] is Generator }
        val found = LinkedHashSet<Int>()
        for (layer in layers) {
            on.facts.view.forEach(layer, outline.box) { item ->
                val maker = if (item.key.part == ItemKey.Part.WHOLE) on.holder(item.key.handle) else null
                val isPattern = maker != null && (board.items[maker] as? Generator)?.type == Generator.TUNING_PATTERN
                if (isPattern && maker !in found && item.isPickedBy(outline, whole = false)) found += maker
            }
        }
        return found
    }

    /** Calls [action] with everything but footprints that is all inside the outline. */
    private fun forEachInside(action: (PlacedItem) -> Unit) {
        val condition = area?.let { RuleCondition.parse("A.enclosedByArea('${board.items[it].id}')").condition }
        val shape = PolygonSet(mutableListOf(Polygon(outline)))
        val seen = HashSet<Int>()
        for (layer in layers) {
            on.facts.view.forEach(layer, outline.box) { item ->
                val handle = item.key.handle
                if (item.key.part != ItemKey.Part.WHOLE || item is FootprintItem || handle == area || !seen.add(handle)) return@forEach
                if (item.box !in outline.box) return@forEach
                val isInside = if (condition != null) on.holds(condition, item) else item.isInside(shape)
                if (isInside) action(item)
            }
        }
    }

    private fun PlacedItem.isInside(shape: PolygonSet): Boolean {
        if (item.isOther) return true
        val covered = PolygonSet()
        addTo(covered, layers.first(), 0, MAX_ERROR, ErrorSide.OUTSIDE)
        if (covered.polygons.isEmpty()) return false
        covered.subtract(shape)
        return covered.polygons.isEmpty()
    }

    private val BoardItem.isOther: Boolean get() =
        this !is Footprint && this !is Group && this !is Generator && this !is Constraint && !isWiring

    private companion object {
        const val MAX_ERROR = 5_000
    }
}
