package dittotrace.model

/**
 * The items of one kind, each under a handle it keeps while the design is open. A table never changes: [edit] makes
 * another that shares every part no edit touched, so an edit costs what it changes and any older table stays whole.
 */
class Table<T : Any> private constructor(private val root: Node<T>, private val height: Int, val end: Int, val size: Int) {
    constructor() : this(Leaf(null, emptySlots()), 0, 0, 0)

    fun isEmpty(): Boolean = size == 0

    /** The item under [handle], null where it was removed or never was. */
    fun find(handle: Int): T? = if (handle in 0 until end) find(root, height, handle) else null

    operator fun get(handle: Int): T = find(handle) ?: throw NoSuchElementException("no item has handle $handle")

    operator fun contains(handle: Int): Boolean = find(handle) != null

    /** Calls [visit] with every item, by handle. */
    fun forEach(visit: (handle: Int, item: T) -> Unit): Unit = visit(root, height, 0, visit)

    private fun visit(node: Node<T>, level: Int, base: Int, visit: (Int, T) -> Unit) {
        when (node) {
            is Leaf -> for (i in 0 until WIDTH) node.items[i]?.let { visit(base + i, it) }
            is Branch -> for (i in 0 until WIDTH) node.nodes[i]?.let { visit(it, level - 1, base + (i shl level * BITS), visit) }
        }
    }

    val items: List<T> get() = ArrayList<T>(size).also { list -> forEach { _, item -> list += item } }

    val handles: IntArray
        get() {
            val found = IntArray(size)
            var count = 0
            forEach { handle, _ -> found[count++] = handle }
            return found
        }

    /** Calls [visit] with each handle whose item is not the same one as in [older]. Parts both share are passed over. */
    fun changesSince(older: Table<T>, visit: (handle: Int, before: T?, after: T?) -> Unit) {
        if (older === this) return
        val top = maxOf(height, older.height)
        compare(older.raised(top), raised(top), top, 0, visit)
    }

    /** The root of a tree of [height] levels that holds this table's. */
    private fun raised(height: Int): Node<T> {
        var node = root
        repeat(height - this.height) { node = Branch<T>(null, emptySlots()).also { above -> above.nodes[0] = node } }
        return node
    }

    private fun compare(before: Node<T>?, after: Node<T>?, level: Int, base: Int, visit: (Int, T?, T?) -> Unit) {
        if (before === after) return
        for (i in 0 until WIDTH) {
            val handle = base + (i shl level * BITS)
            if (level > 0) {
                compare((before as Branch?)?.nodes?.get(i), (after as Branch?)?.nodes?.get(i), level - 1, handle, visit)
            } else {
                val old = (before as Leaf?)?.items?.get(i)
                val new = (after as Leaf?)?.items?.get(i)
                if (old !== new) visit(handle, old, new)
            }
        }
    }

    fun edit(): Editor<T> = Editor(root, height, end, size)

    inline fun edited(change: Editor<T>.() -> Unit): Table<T> = edit().apply(change).table()

    /** Changes to a table under way. The parts it has already copied it changes in place. */
    class Editor<T : Any> internal constructor(private var root: Node<T>, private var height: Int, end: Int, size: Int) {
        /** Marks the parts made since the last [table]. */
        private var owner = Any()

        var end: Int = end
            private set
        var size: Int = size
            private set

        fun find(handle: Int): T? = if (handle in 0 until end) find(root, height, handle) else null

        operator fun get(handle: Int): T = find(handle) ?: throw NoSuchElementException("no item has handle $handle")

        /** Adds [item] and gives its handle, one no item of the table had before. */
        fun add(item: T): Int = end.also { put(it, item) }

        /** Puts [item] under [handle] whether or not anything was there, for tables that go by the handles of another. */
        fun put(handle: Int, item: T) {
            val before = find(handle)
            if (before === item) return
            if (before == null) size++
            end = maxOf(end, handle + 1)
            while (handle ushr (height + 1) * BITS != 0) {
                root = Branch<T>(owner, emptySlots()).also { it.nodes[0] = root }
                height++
            }
            leaf(handle).items[handle and MASK] = item
        }

        operator fun set(handle: Int, item: T) {
            if (get(handle) !== item) leaf(handle).items[handle and MASK] = item
        }

        fun remove(handle: Int) {
            if (find(handle) == null) return
            leaf(handle).items[handle and MASK] = null
            size--
        }

        /** The part that holds [handle], copied with those above it where they were not made here. */
        private fun leaf(handle: Int): Leaf<T> {
            var node = own(root, height).also { root = it }
            var level = height
            while (node is Branch) {
                val i = handle ushr level * BITS and MASK
                level--
                node = own(node.nodes[i], level).also { child -> node.nodes[i] = child }
            }
            return node as Leaf
        }

        private fun own(node: Node<T>?, level: Int): Node<T> = when {
            node != null && node.owner === owner -> node
            node is Branch -> Branch(owner, ArrayList(node.nodes))
            node is Leaf -> Leaf(owner, ArrayList(node.items))
            level > 0 -> Branch(owner, emptySlots())
            else -> Leaf(owner, emptySlots())
        }

        fun table(): Table<T> {
            owner = Any()
            return Table(root, height, end, size)
        }
    }

    internal sealed class Node<T : Any>(val owner: Any?)

    internal class Branch<T : Any>(owner: Any?, val nodes: ArrayList<Node<T>?>) : Node<T>(owner)

    internal class Leaf<T : Any>(owner: Any?, val items: ArrayList<T?>) : Node<T>(owner)

    companion object {
        private const val BITS = 5
        private const val WIDTH = 1 shl BITS
        private const val MASK = WIDTH - 1

        private fun <E> emptySlots() = ArrayList<E?>(WIDTH).also { slots -> repeat(WIDTH) { slots += null } }

        private fun <T : Any> find(root: Node<T>, height: Int, handle: Int): T? {
            var node: Node<T>? = root
            var level = height
            while (node is Branch) node = node.nodes[handle ushr level-- * BITS and MASK]
            return (node as Leaf?)?.items?.get(handle and MASK)
        }

        fun <T : Any> of(items: Iterable<T>): Table<T> = Table<T>().edited { items.forEach { add(it) } }
    }
}
