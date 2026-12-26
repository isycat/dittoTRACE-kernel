package dittotrace.schematic.editing

import dittotrace.geometry.Point
import dittotrace.model.Command
import dittotrace.model.LibraryId
import dittotrace.model.Outcome
import dittotrace.model.Uuid
import dittotrace.schematic.FieldKind
import dittotrace.schematic.Group
import dittotrace.schematic.Schematic
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.Symbol
import dittotrace.schematic.renamed

/** All that is on the first sheet of a finished block that is read as a schematic of its own, and on the sheets below that. */
fun Schematic.asFragment(): Fragment {
    val place = hierarchy.places.first()
    return copied(place, fileAt(place)?.items?.handles?.toSet().orEmpty())
}

/** This in one group that knows it is the block called [source]. Pasted, it can be kept in step with its library. */
fun Fragment.grouped(source: LibraryId, id: Uuid, name: String = source.name): Fragment {
    val inside = items.filterIsInstance<Group>().flatMapTo(HashSet()) { it.members }
    val members = items.map { it.id }.filterTo(LinkedHashSet()) { it !in inside }
    return copy(items = items + Group(id, name, members, source))
}

/**
 * How a placed block and its library differ: the handles of the items that are [changed], and of those that are [gone] from the
 * block, and the items that are [new] in it, where they would be put.
 */
class BlockChanges(val changed: Set<Int>, val gone: Set<Int>, val new: List<SchematicItem>) {
    val isInStep: Boolean get() = changed.isEmpty() && gone.isEmpty() && new.isEmpty()
}

/** What the group at [group] of the sheet in the file at [path] differs in from [block]; null where it is no group. */
fun Schematic.blockChanges(path: String, group: Int, block: Fragment): BlockChanges? {
    val file = files[path] ?: return null
    if (file.items.find(group) !is Group) return null
    val match = BlockMatch(file, group, block, settings.style)
    val changed = match.pairs.filterTo(LinkedHashMap()) { (handle, item) -> match.isChanged(handle, item) }
    return BlockChanges(changed.keys, match.gone, match.new)
}

/**
 * Makes the group at [group] of the sheet in the file at [path] what [block] is now, where it is and turned as it is. Symbols
 * keep their numbers and what ties them to the board. Sheets in the block stay as they are.
 */
data class UpdateBlock(val path: String, val group: Int, val block: Fragment, val seed: Uuid) : Command<Schematic> {
    override val name get() = "Update Block"

    override fun applyTo(design: Schematic): Outcome<Schematic> {
        val file = design.files[path] ?: return Outcome.Refused("There is no sheet $path")
        val old = file.items.find(group) as? Group ?: return Outcome.Refused("The item is not a group", listOf(group))
        val draft = SheetDraft(file, seed)
        draft.refusal(listOf(group))?.let { return it }
        val match = BlockMatch(file, group, block, design.settings.style)
        for ((handle, item) in match.pairs) if (match.isChanged(handle, item)) draft[handle] = draft.renewed(handle, item)
        match.gone.forEach(draft::remove)
        val paste = PasteItems(path, block.copy(items = match.new), Point.ZERO, draft.newId())
        val nextSeed = draft.newId()
        val changed = design.withFiles(design.files + (path to draft.done()))
        val pasted = when (val outcome = if (match.new.isEmpty()) Outcome.Done(changed) else paste.applyTo(changed)) {
            is Outcome.Done -> outcome.design
            is Outcome.Refused -> return outcome
        }
        val ids = match.pairs.entries.associate { (handle, item) -> item.id to file.items[handle].id } + paste.newIds()
        val last = SheetDraft(pasted.files.getValue(path), nextSeed)
        last.regroup(old, match, ids)
        return Outcome.Done(pasted.withFiles(pasted.files + (path to last.done())))
    }

    /** The item of the block in place of the one at [handle], which it is still. */
    private fun SheetDraft.renewed(handle: Int, item: SchematicItem): SchematicItem {
        val old = this[handle]
        if (item !is Symbol || old !is Symbol) return item.renamed(old.id, old.isLocked)
        val name = block.symbols[item.libraryName]?.let(::keep) ?: item.libraryName
        val pins = old.pins.associate { it.number to it.id }
        val reference = old.field(FieldKind.REFERENCE)?.text.orEmpty()
        return item.copy(
            id = old.id,
            localName = name.takeIf { it != item.source.toString() },
            pins = item.pins.map { it.copy(id = pins[it.number] ?: newId()) },
            instances = old.instances,
            fields = item.fields.map { if (it.kind == FieldKind.REFERENCE) it.withText(reference) else it },
            isLocked = old.isLocked,
        )
    }

    /** Puts what the block holds now into its group, and into the groups in it. [ids] are the new ids of the items by the old. */
    private fun SheetDraft.regroup(group: Group, match: BlockMatch, ids: Map<Uuid, Uuid>) {
        val handles = HashMap<Uuid, Int>()
        items.table().forEach { handle, item -> handles[item.id] = handle }
        val inside = match.oldGroups.associateBy { it.name }
        val groups = HashMap<Uuid, Uuid>()
        for (new in match.newGroups) groups[new.id] = inside[new.name]?.id ?: newId()
        fun members(of: Collection<Uuid>) =
            of.mapNotNull { ids[it] ?: groups[it] }.filterTo(LinkedHashSet()) { it in handles || it in groups.values }

        fun put(changed: Group) {
            val handle = handles[changed.id]
            if (handle == null) add(changed) else set(handle, changed)
        }

        for (old in match.oldGroups) if (old.id !in groups.values) handles[old.id]?.let(::remove)
        for (new in match.newGroups) {
            val members = members(new.members)
            if (members.isNotEmpty()) put(new.copy(id = groups.getValue(new.id), members = members))
        }
        val nested = match.newGroups.flatMapTo(HashSet()) { it.members }
        put(group.copy(members = members((match.pairs.values + match.new + match.newGroups).map { it.id }.filter { it !in nested })))
        settle(ids.values.mapNotNull(handles::get))
    }
}
