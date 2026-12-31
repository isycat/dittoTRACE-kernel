package dittotrace.board.constraints

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.Constraint
import dittotrace.board.Footprint
import dittotrace.model.Uuid

/**
 * An item that a constraint names, where it is on the board. [handle] is that of the item itself, or of the [footprint] that it is in
 * and only moves with.
 */
class HeldItem(val item: BoardItem, val handle: Int, val footprint: Footprint? = null) {
    val id: Uuid get() = item.id
    val isLocked: Boolean get() = item.isLocked || footprint?.isLocked == true
}

/** Items and the constraints between them that can only be met together. */
internal class Cluster(val items: List<HeldItem>, val constraints: List<Constraint>)

/** The constraints of a [board] by the items that they name. */
internal class ConstraintGraph(val board: Board) {
    val constraints: Map<Int, Constraint> = LinkedHashMap<Int, Constraint>().also { found ->
        board.items.forEach { handle, item -> if (item is Constraint) found[handle] = item }
    }
    private val byItem: Map<Uuid, List<Constraint>> = LinkedHashMap<Uuid, MutableList<Constraint>>().also { map ->
        for (constraint in constraints.values) for (member in constraint.members) map.getOrPut(member.id, ::ArrayList) += constraint
    }
    private val items: Map<Uuid, HeldItem> = if (byItem.isEmpty()) emptyMap() else named()

    /** The items that move only together because they are in one footprint. */
    private val siblings: Map<Int, List<Uuid>> =
        items.values.filter { it.footprint != null }.groupBy({ it.handle }, { it.id })

    val ids: Set<Uuid> get() = byItem.keys

    operator fun contains(id: Uuid): Boolean = id in byItem

    fun item(id: Uuid): HeldItem? = items[id]

    private fun named(): Map<Uuid, HeldItem> {
        val found = HashMap<Uuid, HeldItem>()
        board.items.forEach { handle, item ->
            if (item is Footprint) {
                item.drawings.forEachIndexed { i, drawing ->
                    if (drawing.isConstrainable && drawing.id in byItem) {
                        found[drawing.id] = HeldItem(item.placed.drawings[i], handle, item)
                    }
                }
                item.pads.forEachIndexed { i, pad ->
                    if (pad.id in byItem) found[pad.id] = HeldItem(pad.copy(at = item.placed.pads[i].at), handle, item)
                }
            } else if (item.isConstrainable && item.id in byItem) {
                found[item.id] = HeldItem(item, handle)
            }
        }
        return found
    }

    /** All that hangs together with the item [seed]. Its ids are added to [visited]. */
    fun cluster(seed: Uuid, visited: MutableSet<Uuid> = HashSet()): Cluster {
        val names = linkedSetOf(seed)
        val used = LinkedHashSet<Constraint>()
        val open = ArrayDeque(names)
        while (open.isNotEmpty()) {
            val id = open.removeLast()
            val inSameFootprint = items[id]?.takeIf { it.footprint != null }?.let { siblings[it.handle] }.orEmpty()
            val own = byItem[id].orEmpty().filter(used::add)
            for (other in inSameFootprint + own.flatMap { constraint -> constraint.members.map { it.id } }) {
                if (names.add(other)) open += other
            }
        }
        visited += names
        return Cluster(names.mapNotNull(items::get), used.toList())
    }

    /** What hangs together with any of [seeds]: one cluster for each group that does not depend on the others. */
    fun clusters(seeds: Iterable<Uuid>): List<Cluster> {
        val visited = HashSet<Uuid>()
        return seeds.mapNotNull { seed -> if (seed in this && seed !in visited) cluster(seed, visited) else null }
    }
}
