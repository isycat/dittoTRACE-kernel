package dittotrace.board.sync

import dittotrace.board.Board
import dittotrace.board.Footprint
import dittotrace.board.Group
import dittotrace.board.sync.ChangeId.Kind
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
        val change = footprint.change(Kind.GROUP)
        if (current == wanted?.id || !log.isChosen(change)) return
        if (current != null) {
            log.wants(change, "Removed ${footprint.reference} from group '${groups.getValue(current).name}'.")
            takeOut(footprint.id, current)
            if (groups.getValue(current).members.size < 2) remove(current)
        }
        if (wanted != null) {
            log.wants(change, "Added ${footprint.reference} to group '${wanted.group.name}'.")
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

    /** Whether group [id] is to change as [text] says. For one that is new that follows from what was put into it. */
    private fun wants(id: Uuid, detail: String, text: String): Boolean {
        if (id in old) return log.wants(ChangeId(Kind.GROUP, "$id", detail), text)
        log.did(text)
        return true
    }

    private fun isChosen(id: Uuid) = id !in old || log.isChosen(ChangeId(Kind.GROUP, "$id", PLACE))

    /** Names the groups as the schematic does, and puts them into each other as they are there. */
    fun nest() {
        // A group that holds nothing but groups has no part that would have made it.
        val waiting = ArrayDeque(groups.keys)
        while (waiting.isNotEmpty()) {
            val id = waiting.removeFirst()
            val parent = design.group(id)?.let(design::parentOf)?.takeIf { isChosen(id) } ?: continue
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
        if (current == wanted || !isChosen(id)) return
        val name = groups.getValue(id).name
        // A group that the schematic does not know was made on the board and keeps what it has.
        if (current != null && (wanted != null || design.group(current) != null)) {
            if (wanted == null) wants(id, PLACE, "Removed group '$name' from group '${groups.getValue(current).name}'.")
            takeOut(id, current)
        }
        if (wanted != null) {
            wants(id, PLACE, "Added group '$name' to group '${groups.getValue(wanted).name}'.")
            putIn(id, wanted)
        }
    }

    private fun rename(id: Uuid, wanted: DesignGroup) {
        val group = groups.getValue(id)
        val source = wanted.group.source?.takeIf { it.isComplete }
        val (from, to) = group.source to source
        val isNamed = group.name != wanted.group.name &&
            wants(id, "name", "Changed group name from '${group.name}' to '${wanted.group.name}'.")
        val isLinked = from != to &&
            wants(id, "source", "Changed group library link from '${from ?: LibraryId.NONE}' to '${to ?: LibraryId.NONE}'.")
        groups[id] = group.copy(name = if (isNamed) wanted.group.name else group.name, source = if (isLinked) to else from)
    }

    /** Calls [action] with the handle and the new state of each group that changed: no handle for a new one, no state for one that is gone. */
    fun forEachChange(action: (Int?, Group?) -> Unit) {
        for (id in old.keys + groups.keys) if (old[id] != groups[id]) action(handles[id], groups[id])
    }

    private companion object {
        const val PLACE = "place"
    }
}
