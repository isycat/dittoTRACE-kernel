package dittotrace.routing

import dittotrace.board.view.PlacedItem
import dittotrace.geometry.BoxTree
import dittotrace.geometry.CornerMode
import dittotrace.geometry.Point
import dittotrace.geometry.Shape
import dittotrace.geometry.isArcSegment

/**
 * All things on a board as the router sees them. A [branch] shares them with its world and changes on its own, so that a
 * route can be tried and dropped; [commit] takes the changes of a branch over.
 */
class World private constructor(val rules: RoutingRules, val cornerMode: CornerMode, val parent: World?) {
    constructor(rules: RoutingRules, cornerMode: CornerMode = CornerMode.MITERED_45) : this(rules, cornerMode, null)

    internal val root: World = parent?.root ?: this
    val isRoot: Boolean get() = parent == null
    val depth: Int = if (parent == null) 0 else parent.depth + 1

    /** The things on each single layer, then those on more than one. */
    internal var trees: Array<BoxTree> = parent?.trees?.copyOf() ?: arrayOf(BoxTree.EMPTY)

    /** What was put in here, or in the branches this one comes from, by their slots less [firstSlot]. */
    internal val own: ArrayList<RoutedItem?> = if (parent == null || parent.isRoot) ArrayList() else ArrayList(parent.own)
    internal val firstSlot: Int = if (parent == null) {
        0
    } else if (parent.isRoot) {
        root.own.size
    } else {
        parent.firstSlot
    }
    private val freeSlots = ArrayList<Int>()

    /** Things of the root that are not here any more. */
    internal val gone: LinkedHashSet<RoutedItem> = if (parent == null || parent.isRoot) LinkedHashSet() else LinkedHashSet(parent.gone)

    /** The joints at each place. A branch has those places where something changed. */
    internal val joints: HashMap<Point, List<Joint>> = if (parent == null || parent.isRoot) HashMap() else HashMap(parent.joints)

    /** Of the root alone: its things by net and by what they stand for. */
    internal val byNet = HashMap<Int, LinkedHashSet<RoutedItem>>()
    internal var byParent: HashMap<PlacedItem, MutableList<RoutedItem>>? = null
    internal val edgeOpenings = ArrayList<Shape>()

    /** Clusters of things of the root that are too large, until the root changes. */
    private val ownCrowds = HashSet<CrowdKey>()
    internal val crowds: MutableSet<CrowdKey> get() = root.ownCrowds

    /** No clearance is larger than this. */
    var largestClearance: Int = parent?.largestClearance ?: DEFAULT_LARGEST

    fun branch(): World = World(rules, cornerMode, this)

    // Finding.

    fun joint(at: Point, layer: Int, net: Int): Joint? = jointsAt(at)?.find { it.net == net && layer in it.layers }

    fun joint(at: Point, item: RoutedItem): Joint? = joint(at, item.layers.start, item.net)

    fun joint(at: Point, line: Line): Joint? = joint(at, line.layers.start, line.net)

    internal fun jointsAt(at: Point): List<Joint>? = joints[at] ?: if (isRoot) null else root.joints[at]

    /** All joints of the root. */
    internal val allJoints: List<Joint> get() = root.joints.values.flatten()

    /** All that was put into this branch and is still in it. */
    val added: List<RoutedItem> get() = if (isRoot) emptyList() else own.filterNotNull()

    /** All of the root that this branch has not. */
    val removed: Collection<RoutedItem> get() = gone

    val all: List<RoutedItem> get() = if (isRoot) own.filterNotNull() else root.own.filterNotNull().filter { it !in gone } + added

    // Changing.

    fun addEdgeOpening(shape: Shape) {
        root.edgeOpenings += shape
    }

    /** Puts [item] in as it is. */
    fun add(item: RoutedItem) {
        register(item)
        val index = treeOf(item)
        if (index >= trees.size) trees = trees.copyInto(Array(index + 1) { BoxTree.EMPTY })
        trees[index] = trees[index].with(item.slot, boxOf(item))
        linkAll(item)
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

    internal fun twin(piece: LinkedItem): LinkedItem? {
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

    internal fun register(item: RoutedItem) {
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

    internal fun linkAll(item: RoutedItem) {
        when (item) {
            is RoutedSegment, is RoutedArc -> for (i in 0..1) link(item.anchor(i), item)
            is RoutedVia -> link(item.at, item)
            is Solid -> if (item.isRoutable) link(item.at, item)
            is Line, is Hole -> error("Lines and holes are in a world by their parts and owners.")
        }
    }

    private fun link(at: Point, item: RoutedItem) = change(at, item.net, item.layers) { it.with(item) }

    /** Makes one joint of all of [net] at [at] that share a layer with [layers], and changes it. */
    internal inline fun change(at: Point, net: Int, layers: LayerRange, action: (Joint) -> Joint) {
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

    internal fun treeOf(item: RoutedItem): Int = if (item.layers.isSingle && item.hole == null) item.layers.start + 1 else SPANNING

    internal companion object {
        const val SPANNING = 0
        private const val DEFAULT_LARGEST = 800_000
    }
}
