package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.Group
import dittotrace.model.LibraryId
import dittotrace.model.Uuid

/** Changes to the groups of a [board], so that they hold what those of the schematic do. */
internal class GroupUpdates(board: Board, private val log: UpdateLog) {
    private val design = log.design
    private val handles = HashMap<Uuid, Int>()
    private val old = LinkedHashMap<Uuid, Group>()

    init {
        board.items.forEach { handle, item ->
            if (item is Group) {
                handles[item.id] = handle
                old[item.id] = item
            }
        }
    }

    private val groups = LinkedHashMap(old)
    private val parents = HashMap<Uuid, Uuid>().also { map ->
        for (group in old.values) for (member in group.members) map[member] = group.id
    }

    /** Puts [footprint] into the group that stands for [wanted], or into none. */
    fun put(footprint: Footprint, wanted: DesignGroup?) {
        val current = parents[footprint.id]
        if (current == wanted?.id) return
        if (current != null) {
            log.did("Removed ${footprint.reference} from group '${groups.getValue(current).name}'.")
            takeOut(footprint.id, current)
            if (groups.getValue(current).members.size < 2) remove(current)
        }
        if (wanted != null) {
            log.did("Added ${footprint.reference} to group '${wanted.group.name}'.")
            putIn(footprint.id, ofBoard(wanted).id)
        }
    }

    private fun ofBoard(group: DesignGroup): Group =
        groups.getOrPut(group.id) { Group(group.id, group.group.name, emptyList(), group.group.source?.takeIf { it.isComplete }) }

    private fun takeOut(member: Uuid, from: Uuid) {
        val group = groups.getValue(from)
        groups[from] = group.copy(members = group.members - member)
        parents -= member
    }

    private fun putIn(member: Uuid, to: Uuid) {
        val group = groups.getValue(to)
        groups[to] = group.copy(members = group.members + member)
        parents[member] = to
    }

    private fun remove(group: Uuid) {
        groups.getValue(group).members.forEach(parents::remove)
        parents[group]?.let { takeOut(group, it) }
        groups -= group
    }

    /** Names the groups as the schematic does, and puts them into each other as they are there. */
    fun nest() {
        // A group that holds nothing but groups has no part that would have made it.
        val waiting = ArrayDeque(groups.keys)
        while (waiting.isNotEmpty()) {
            val parent = design.group(waiting.removeFirst())?.let(design::parentOf) ?: continue
            if (parent.id !in groups) waiting += ofBoard(parent).id
        }
        for (id in groups.keys.toList()) design.group(id)?.let { rename(id, it) }
        for (id in groups.keys.toList()) {
            val group = design.group(id) ?: continue
            move(id, design.parentOf(group)?.id?.takeIf { it != id })
        }
    }

    /** Puts group [id] into the [wanted] one, or into none. */
    private fun move(id: Uuid, wanted: Uuid?) {
        val current = parents[id]
        if (current == wanted) return
        val name = groups.getValue(id).name
        // A group that the schematic does not know was made on the board and keeps what it has.
        if (current != null && (wanted != null || design.group(current) != null)) {
            if (wanted == null) log.did("Removed group '$name' from group '${groups.getValue(current).name}'.")
            takeOut(id, current)
        }
        if (wanted != null) {
            log.did("Added group '$name' to group '${groups.getValue(wanted).name}'.")
            putIn(id, wanted)
        }
    }

    private fun rename(id: Uuid, wanted: DesignGroup) {
        val group = groups.getValue(id)
        val source = wanted.group.source?.takeIf { it.isComplete }
        if (group.name != wanted.group.name) log.did("Changed group name from '${group.name}' to '${wanted.group.name}'.")
        if (group.source != source) {
            log.did("Changed group library link from '${group.source ?: LibraryId.NONE}' to '${source ?: LibraryId.NONE}'.")
        }
        groups[id] = group.copy(name = wanted.group.name, source = source)
    }

    /** Calls [action] with the handle and the new state of each group that changed: no handle for a new one, no state for one that is gone. */
    fun forEachChange(action: (Int?, Group?) -> Unit) {
        for (id in old.keys + groups.keys) if (old[id] != groups[id]) action(handles[id], groups[id])
    }
}
