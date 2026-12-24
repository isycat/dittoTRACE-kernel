package dittotrace.routing

import dittotrace.board.view.PlacedItem
import dittotrace.geometry.Box
import dittotrace.geometry.BoxTree
import dittotrace.geometry.CornerMode
import dittotrace.geometry.Point
import dittotrace.geometry.Shape

/**
 * All things on a board as the router sees them. A [branch] shares them with its world and changes on its own, so that a
 * route can be tried and dropped; [commit] takes the changes of a branch over.
 */
class World private constructor(val rules: RoutingRules, val cornerMode: CornerMode, val parent: World?) {
    constructor(rules: RoutingRules, cornerMode: CornerMode = CornerMode.MITERED_45) : this(rules, cornerMode, null)

    private val root: World = parent?.root ?: this
    val isRoot: Boolean get() = parent == null
    val depth: Int = if (parent == null) 0 else parent.depth + 1

    /** The things on each single layer, then those on more than one. */
    private var trees: Array<BoxTree> = parent?.trees?.copyOf() ?: arrayOf(BoxTree.EMPTY)

    /** What was put in here, or in the branches this one comes from, by their slots less [firstSlot]. */
    private val own: ArrayList<RoutedItem?> = if (parent == null || parent.isRoot) ArrayList() else ArrayList(parent.own)
    private val firstSlot: Int = if (parent == null) {
        0
    } else if (parent.isRoot) {
        root.own.size
    } else {
        parent.firstSlot
    }
    private val freeSlots = ArrayList<Int>()

    /** Things of the root that are not here any more. */
    private val gone: LinkedHashSet<RoutedItem> = if (parent == null || parent.isRoot) LinkedHashSet() else LinkedHashSet(parent.gone)

    /** The joints at each place. A branch has those places where something changed. */
    private val joints: HashMap<Point, List<Joint>> = if (parent == null || parent.isRoot) HashMap() else HashMap(parent.joints)

    /** Of the root alone: its things by net and by what they stand for. */
    private val byNet = HashMap<Int, LinkedHashSet<RoutedItem>>()
    private var byParent: HashMap<PlacedItem, MutableList<RoutedItem>>? = null
    private val edgeOpenings = ArrayList<Shape>()

    /** Clusters of things of the root that are too large, until the root changes. */
    private val ownCrowds = HashSet<CrowdKey>()
    internal val crowds: MutableSet<CrowdKey> get() = root.ownCrowds

    /** No clearance is larger than this. */
    var largestClearance: Int = parent?.largestClearance ?: DEFAULT_LARGEST

    fun branch(): World = World(rules, cornerMode, this)

    // Finding.

    private fun itemAt(slot: Int): RoutedItem? = if (slot < firstSlot) root.own[slot] else own[slot - firstSlot]

    /** Calls [action] for all that may be within [largestClearance] of [box] on [layers], until it gives false. */
    internal inline fun near(box: Box, layers: LayerRange, action: (RoutedItem) -> Boolean) {
        val around = box.inflated(largestClearance)
        for (index in trees.indices) {
            if (index != SPANNING && index - 1 !in layers) continue
            val isOpen = trees[index].all(around) { slot ->
                val item = itemAt(slot)
                item == null || !item.layers.overlaps(layers) || action(item)
            }
            if (!isOpen) return
        }
    }

    /** What is at [p], by its shape alone. */
    fun at(p: Point): List<RoutedItem> {
        val found = ArrayList<RoutedItem>()
        near(Box(p.x, p.y, p.x, p.y), LayerRange.ALL) { item ->
            if (item.shape(-1)?.collides(p) == true) found += item
            val hole = item.hole
            if (hole != null && hole.shape(-1).collides(p)) found += hole
            true
        }
        return found
    }

    fun joint(at: Point, layer: Int, net: Int): Joint? = jointsAt(at)?.find { it.net == net && layer in it.layers }

    fun joint(at: Point, item: RoutedItem): Joint? = joint(at, item.layers.start, item.net)

    fun joint(at: Point, line: Line): Joint? = joint(at, line.layers.start, line.net)

    private fun jointsAt(at: Point): List<Joint>? = joints[at] ?: if (isRoot) null else root.joints[at]

    /** All joints of the root. */
    internal val allJoints: List<Joint> get() = root.joints.values.flatten()

    /** The joints in [box] on [layers] where something of [kinds] is. */
    fun joints(box: Box, layers: LayerRange = LayerRange.ALL, kinds: Int = Kinds.ANY): List<Joint> {
        val found = ArrayList<Joint>()
        val seen = HashSet<Point>()
        near(box, layers) { item ->
            for (i in 0 until item.anchorCount) {
                val at = item.anchor(i)
                if (at !in box || !seen.add(at)) continue
                jointsAt(at)?.filterTo(found) { it.layers.overlaps(layers) && it.count(kinds) > 0 }
            }
            true
        }
        return found
    }

    fun itemsOfNet(net: Int, kinds: Int = Kinds.ANY): List<RoutedItem> {
        val found = ArrayList<RoutedItem>()
        fun offer(item: RoutedItem) {
            if (item.isRoutable && item.isOf(kinds)) found += item
        }
        if (!isRoot) for (item in own) if (item != null && item.net == net) offer(item)
        root.byNet[net]?.forEach { if (it !in gone) offer(it) }
        return found
    }

    /** The things of the root that stand for [item]. */
    fun itemsOf(item: PlacedItem): List<RoutedItem> {
        val map = root.byParent ?: HashMap<PlacedItem, MutableList<RoutedItem>>().also { made ->
            for (it in root.own) it?.parent?.let { parent -> made.getOrPut(parent) { ArrayList() } += it }
            root.byParent = made
        }
        return map[item].orEmpty()
    }

    fun via(handle: ViaHandle): RoutedVia? = joint(handle.at, handle.layers.start, handle.net)?.links?.firstNotNullOfOrNull {
        if (it is RoutedVia && it.net == handle.net && it.layers.overlaps(handle.layers)) it else null
    }

    /** All that was put into this branch and is still in it. */
    val added: List<RoutedItem> get() = if (isRoot) emptyList() else own.filterNotNull()

    /** All of the root that this branch has not. */
    val removed: Collection<RoutedItem> get() = gone

    val all: List<RoutedItem> get() = if (isRoot) own.filterNotNull() else root.own.filterNotNull().filter { it !in gone } + added

    fun isGone(item: RoutedItem): Boolean = item in gone

    /** Whether [at] is where castellated holes open the edge. */
    internal fun opensEdge(at: Point): Boolean = root.edgeOpenings.any { it.collides(at) }

    // Changing.

    fun addEdgeOpening(shape: Shape) {
        root.edgeOpenings += shape
    }

    /** Puts many things in at once, which is faster than one by one. Only for a root that is empty. */
    fun addAll(items: List<RoutedItem>) {
        check(isRoot && own.isEmpty())
        val slots = ArrayList<MutableList<Int>>()
        for (item in items) {
            register(item)
            val index = treeOf(item)
            while (slots.size <= index) slots += ArrayList<Int>()
            slots[index] += item.slot
            linkAll(item)
        }
        trees = Array(maxOf(1, slots.size)) { index ->
            val here = slots.getOrNull(index).orEmpty()
            BoxTree.of(here.map { boxOf(own[it]!!) }, here.toIntArray())
        }
    }

    /** Puts [item] in as it is. */
    fun add(item: RoutedItem) {
        register(item)
        val index = treeOf(item)
        if (index >= trees.size) trees = trees.copyInto(Array(index + 1) { BoxTree.EMPTY })
        trees[index] = trees[index].with(item.slot, boxOf(item))
        linkAll(item)
    }

    /** Puts [piece] in unless one just like it is there. Whether it was put in. */
    fun addUnlessThere(piece: LinkedItem): Boolean {
        if (piece is RoutedSegment && (piece.segment.a == piece.segment.b || twin(piece) != null)) return false
        if (piece is RoutedArc && twin(piece) != null) return false
        add(piece)
        return true
    }

    /** Puts in the pieces of [line] and links it to them, or to those just like them that are there unless [allowsTwins]. */
    fun add(line: Line, allowsTwins: Boolean = false) {
        check(!line.isLinked)
        for (arc in line.path.arcs) link(line, RoutedArc.of(line, arc), allowsTwins)
        for (i in 0 until line.path.segmentCount) {
            if (line.path.isArcSegment(i)) continue
            val segment = line.path.segment(i)
            if (segment.a != segment.b) link(line, RoutedSegment.of(line, segment), allowsTwins)
        }
    }

    private fun link(line: Line, piece: LinkedItem, allowsTwins: Boolean) {
        val twin = if (allowsTwins) null else twin(piece)
        if (twin == null) add(piece)
        line.link(twin ?: piece)
    }

    private fun twin(piece: LinkedItem): LinkedItem? {
        val a = piece.anchor(0)
        val b = piece.anchor(1)
        return joint(a, piece)?.links?.firstNotNullOfOrNull {
            val isTwin = it.kind == piece.kind && it.layers.start == piece.layers.start &&
                ((it.anchor(0) == a && it.anchor(1) == b) || (it.anchor(0) == b && it.anchor(1) == a))
            if (isTwin) it as LinkedItem else null
        }
    }

    fun remove(item: RoutedItem) {
        when (item) {
            is Line -> return remove(item)
            is RoutedSegment, is RoutedArc -> for (i in 0..1) change(item.anchor(i), item.net, item.layers) { it.without(item) }
            is RoutedVia -> rebuildJoint(item.at, item)
            is Solid -> if (item.isRoutable) rebuildJoint(item.at, item)
            is Hole -> return
        }
        if (!isRoot && item.slot < firstSlot) {
            gone += item
        } else {
            own[item.slot - firstSlot] = null
            if (isRoot) unregister(item)
        }
        val index = treeOf(item)
        trees[index] = trees[index].without(item.slot, boxOf(item))
        if (item.home === this) item.home = null
    }

    /** Takes the pieces of [line] out, and its via where it is linked to it. */
    fun remove(line: Line) {
        for (item in line.links) remove(item)
        line.clearLinks()
    }

    fun replace(old: RoutedItem, new: RoutedItem) {
        remove(old)
        add(new)
    }

    fun replace(old: Line, new: Line, allowsTwins: Boolean = false) {
        remove(old)
        add(new, allowsTwins)
    }

    fun lockJoint(at: Point, item: RoutedItem, isLocked: Boolean) = change(at, item.net, item.layers) { it.locked(isLocked) }

    /** Forgets ranks, and those of [marks], of all that was put into this branch. */
    fun clearRanks(marks: Int = Marks.HEAD or Marks.VIOLATION) {
        for (item in own) {
            item?.rank = -1
            item?.mark(item.marks and marks.inv())
        }
    }

    fun removeMarked(marks: Int) {
        for (item in own.toList()) if (item != null && item.marks and marks != 0) remove(item)
    }

    /** Takes over what [branch] changed. The branch and all others are of no use then. */
    fun commit(branch: World) {
        if (branch.isRoot) return
        for (item in branch.gone) remove(item)
        for (item in branch.own) {
            if (item == null) continue
            item.rank = -1
            item.unmark()
            add(item)
        }
    }

    private fun register(item: RoutedItem) {
        val free = if (isRoot && freeSlots.isNotEmpty()) freeSlots.removeLast() else -1
        if (free >= 0) {
            own[free] = item
            item.slot = free
        } else {
            item.slot = firstSlot + own.size
            own += item
        }
        item.home = this
        if (!isRoot) return
        ownCrowds.clear()
        if (item.net != NoNet.NEVER) byNet.getOrPut(item.net) { LinkedHashSet() } += item
        val parent = item.parent
        if (parent != null) byParent?.getOrPut(parent) { ArrayList() }?.add(item)
    }

    private fun unregister(item: RoutedItem) {
        ownCrowds.clear()
        freeSlots += item.slot
        byNet[item.net]?.remove(item)
        val parent = item.parent
        if (parent != null) byParent?.get(parent)?.removeAll { it === item }
    }

    // Joints.

    private fun linkAll(item: RoutedItem) {
        when (item) {
            is RoutedSegment, is RoutedArc -> for (i in 0..1) link(item.anchor(i), item)
            is RoutedVia -> link(item.at, item)
            is Solid -> if (item.isRoutable) link(item.at, item)
            is Line, is Hole -> error("Lines and holes are in a world by their parts and owners.")
        }
    }

    private fun link(at: Point, item: RoutedItem) = change(at, item.net, item.layers) { it.with(item) }

    /** Makes one joint of all of [net] at [at] that share a layer with [layers], and changes it. */
    private inline fun change(at: Point, net: Int, layers: LayerRange, action: (Joint) -> Joint) {
        val here = jointsAt(at).orEmpty()
        var joint = Joint(at, net, layers)
        val rest = ArrayList<Joint>(here.size + 1)
        for (other in here) if (other.net == net && layers.overlaps(other.layers)) joint = joint.merged(other) else rest += other
        rest += action(joint)
        joints[at] = rest
    }

    /** Takes [item], which may hold a joint of several layers together, out of its joint. */
    private fun rebuildJoint(at: Point, item: RoutedItem) {
        val joint = joint(at, item) ?: return
        joints[at] = jointsAt(at).orEmpty().filter { it.net != item.net || !it.layers.overlaps(item.layers) }
        for (link in joint.links) if (link !== item) link(at, link)
    }

    private fun treeOf(item: RoutedItem): Int = if (item.layers.isSingle && item.hole == null) item.layers.start + 1 else SPANNING

    internal fun boxOf(item: RoutedItem): Box {
        var box = Box.EMPTY
        if (item is RoutedVia) {
            for (layer in item.form.shapeLayers) box = box.merged(item.shape(layer).box)
        } else {
            box = item.shape(item.layers.start)?.box ?: box
        }
        return item.hole?.let { box.merged(it.shape(0).box) } ?: box
    }

    internal companion object {
        const val SPANNING = 0
        private const val DEFAULT_LARGEST = 800_000
    }
}
