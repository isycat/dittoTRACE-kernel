package dittotrace.board

import dittotrace.model.Table
import dittotrace.model.Uuid

/** A net, with the net [chain] it is part of and the pads that chain ends at, where the design says so. */
data class Net(
    val name: String,
    val chain: String = "",
    val firstEnd: Uuid? = null,
    val lastEnd: Uuid? = null,
    /** Whether a person has said that it is the board's own, which its schematic does not have. */
    val isOwn: Boolean = false,
) {
    val isInChain: Boolean get() = chain.isNotEmpty() || firstEnd != null || lastEnd != null
}

/** The nets of a board. Items name them by handle, and [NONE] is what is not connected. */
class Nets private constructor(val table: Table<Net>, private val byName: Map<String, Int>) {
    constructor() : this(Table.of(listOf(Net(""))), mapOf("" to NONE))

    operator fun get(handle: Int): Net = table[handle]

    fun name(handle: Int): String = table.find(handle)?.name.orEmpty()

    fun find(name: String): Int? = byName[name]

    val size: Int get() = table.size

    fun edited(change: Editor.() -> Unit): Nets = Editor(table.edit(), HashMap(byName)).apply(change).nets()

    /** Changes to the nets under way. */
    class Editor internal constructor(private val table: Table.Editor<Net>, private val byName: HashMap<String, Int>) {
        /** The handle of the net called [name], which is made where there is none. */
        fun named(name: String): Int = byName.getOrPut(name) { table.add(Net(name)) }

        operator fun get(handle: Int): Net = table[handle]

        operator fun set(handle: Int, net: Net) {
            val old = table[handle].name
            if (old != net.name) {
                byName.remove(old)
                byName[net.name] = handle
            }
            table[handle] = net
        }

        /** Calls the nets under the handles in [names] as those say, all at once, so that they can take names from each other. */
        fun rename(names: Map<Int, String>) {
            for (handle in names.keys) byName.remove(table[handle].name)
            for ((handle, name) in names) {
                require(byName.put(name, handle) == null) { "another net is called $name" }
                table[handle] = table[handle].copy(name = name)
            }
        }

        fun remove(handle: Int) {
            if (handle == NONE) return
            byName.remove(table[handle].name)
            table.remove(handle)
        }

        fun nets(): Nets = Nets(table.table(), byName)
    }

    companion object {
        /** The handle of what is not connected. */
        const val NONE: Int = 0
    }
}

/** This item on the net [net] of its board. */
fun NetItem.onNet(net: Int): NetItem = if (net == this.net) {
    this
} else {
    when (this) {
        is TrackSegment -> copy(net = net)
        is TrackArc -> copy(net = net)
        is Via -> copy(net = net)
        is Pad -> copy(net = net)
        is Zone -> copy(net = net)
        is BoardShape -> copy(net = net)
    }
}
