package dittotrace.schematic.editing

import dittotrace.geometry.Box
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.schematic.Group
import dittotrace.schematic.LibrarySymbol
import dittotrace.schematic.Line
import dittotrace.schematic.SchematicItem
import dittotrace.schematic.SheetFile
import dittotrace.schematic.Symbol
import dittotrace.schematic.connectionBox
import dittotrace.schematic.isConnectedAt
import dittotrace.schematic.isWired
import kotlin.random.Random

/**
 * A sheet while a command changes it. It knows where its items are, so that what a change leads to is looked for near it
 * alone. The ids of new items follow from [seed], so that a command does the same each time it is applied.
 */
class SheetDraft(file: SheetFile, seed: Uuid) {
    /** The sheet as it was, with the library symbols that were added. */
    var file: SheetFile = file
        private set
    private val items = file.items.edit()
    private var places = file.places.connections
    private val groups = file.places.groups.toMutableSet()
    private val groupOf: MutableMap<Uuid, Int> by lazy {
        groups.flatMap { handle -> (items[handle] as Group).members.map { it to handle } }.toMap(HashMap())
    }
    private val random = Random(seed.high xor seed.low)

    /** Where items were changed, before and after. */
    private val changed = ArrayList<Box>()

    /** The library symbols that items changed or removed no longer use. */
    private val left = HashSet<String>()

    fun newId(): Uuid = Uuid.random(random)

    fun find(handle: Int): SchematicItem? = items.find(handle)

    operator fun get(handle: Int): SchematicItem = items[handle]

    fun add(item: SchematicItem): Int {
        val handle = items.add(item)
        placed(handle, item)
        if (item is Group) {
            for (member in item.members) groupOf[member] = handle
            groups += handle
        }
        return handle
    }

    operator fun set(handle: Int, item: SchematicItem) {
        val before = items[handle]
        if (before === item) return
        left += before.usedSymbols - item.usedSymbols
        lifted(handle, before)
        if (item is Group || before is Group) {
            (before as? Group)?.members?.forEach { groupOf -= it }
            (item as? Group)?.members?.forEach { groupOf[it] = handle }
        }
        items[handle] = item
        placed(handle, item)
    }

    /** Takes an item off the sheet and out of its group, and the group too where nothing is left in it. */
    fun remove(handle: Int) {
        val item = items.find(handle) ?: return
        left += item.usedSymbols
        lifted(handle, item)
        if (item is Group) {
            item.members.forEach { groupOf -= it }
            groups -= handle
        }
        items.remove(handle)
        leaveGroup(item.id)
    }

    /** Takes [item] out of its group, and the group away where nothing else is in it. */
    fun leaveGroup(item: Uuid) {
        val inside = groupOf.remove(item) ?: return
        val group = items.find(inside) as Group? ?: return
        if (group.members.size > 1) items[inside] = group.copy(members = group.members - item) else remove(inside)
    }

    /** Puts [item] into the group of [other], where that is in one. */
    fun joinGroup(item: Uuid, other: Uuid) {
        val handle = groupOf[other] ?: return
        val group = items[handle] as Group
        items[handle] = group.copy(members = group.members + item)
        groupOf[item] = handle
    }

    /** The group that [item] is in itself. */
    fun groupOf(item: Uuid): Group? = groupOf[item]?.let { items[it] as Group }

    private fun placed(handle: Int, item: SchematicItem) {
        val box = file.connectionBox(item)
        if (box.isEmpty) return
        places = places.with(handle, box)
        changed += box
    }

    private fun lifted(handle: Int, item: SchematicItem) {
        val box = file.connectionBox(item)
        if (box.isEmpty) return
        places = places.without(handle, box)
        changed += box
    }

    /** The items that can be connected whose points span a box that meets [box], in the order they came to the sheet. */
    fun near(box: Box): List<Int> {
        val found = ArrayList<Int>()
        places.forEach(box) { found += it }
        found.sort()
        return found
    }

    fun near(p: Point): List<Int> = near(Box(p.x, p.y, p.x, p.y))

    /** What is connected at [p], not lines that pass it. */
    fun connectedAt(p: Point): List<Int> = near(p).filter { file.isConnectedAt(items[it], p) }

    /** The wires and buses that meet [box]. */
    fun linesNear(box: Box): List<Int> = near(box).filter { (items[it] as? Line)?.isWired == true }

    /** The boxes of the changes since the last call. */
    fun takeChanged(): List<Box> = changed.toList().also { changed.clear() }

    /** Counts what is at [p] as changed. */
    fun touch(p: Point) {
        changed += Box(p.x, p.y, p.x, p.y)
    }

    fun touchAll() {
        places.forEach { handle -> changed += file.connectionBox(items[handle]) }
    }

    /** Has the sheet keep a copy of [symbol], and gives the name that it goes by there. */
    fun keep(symbol: LibrarySymbol): String {
        val (with, name) = file.keeping(symbol)
        file = with
        left -= name
        return name
    }

    /** The sheet with the changes, and without the library symbols that nothing uses any more because of them. */
    fun done(): SheetFile {
        val after = file.withItems(items.table(), places, groups)
        return if (left.isEmpty()) after else after.withoutUnused(left)
    }
}

/** This without those of the library symbols called [names] that nothing uses. */
internal fun SheetFile.withoutUnused(names: Set<String>): SheetFile {
    val unused = names - items.items.flatMapTo(HashSet()) { it.usedSymbols }
    return if (unused.none { it in symbols }) this else copy(symbols = symbols - unused)
}

/** The names of the library symbols that this is drawn from, itself or in a variant of the design. */
internal val SchematicItem.usedSymbols: Set<String>
    get() {
        if (this !is Symbol) return emptySet()
        val others = instances.flatMap { it.variants.values }.mapNotNull { it.symbol?.toString() }
        return if (others.isEmpty()) setOf(libraryName) else others.toSet() + libraryName
    }
