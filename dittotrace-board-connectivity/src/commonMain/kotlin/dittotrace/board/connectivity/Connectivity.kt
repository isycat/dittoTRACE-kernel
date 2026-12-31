package dittotrace.board.connectivity

import dittotrace.board.Board
import dittotrace.board.BoardItem
import dittotrace.board.BoardShape
import dittotrace.board.Footprint
import dittotrace.board.ItemKey
import dittotrace.board.Nets
import dittotrace.board.Track
import dittotrace.board.TrackArc
import dittotrace.board.TrackSegment
import dittotrace.board.UnusedRings
import dittotrace.board.Via
import dittotrace.board.Zone
import dittotrace.geometry.Box
import dittotrace.geometry.BoxTree
import dittotrace.geometry.IntList
import dittotrace.geometry.outline
import dittotrace.geometry.toList
import dittotrace.model.Layer
import dittotrace.model.Table
import dittotrace.work.forEachInParallel
import dittotrace.work.mapInParallel

/**
 * What the copper of [board] joins. It does not change: [after] makes that of an edited board from it, for which only what
 * changed is looked at again. All it tells is the same as if it had been made anew.
 */
class Connectivity private constructor(
    val board: Board,
    private val graph: Graph,
    private val byNet: Table<IntArray>,
    private val wirings: Table<NetWiring>,
    /** Nodes whose nets may not suit what they are joined to. */
    private val unsettled: IntArray,
) {
    private val nodes: Table<Node> get() = graph.nodes
    private val links: Table<IntArray> get() = graph.links
    private val tree: BoxTree get() = graph.tree
    private val byItem: Table<IntArray> get() = graph.byItem

    /** What is joined on [net], and the shortest lines that would join the rest. */
    fun wiring(net: Int): NetWiring = wirings.find(net) ?: NetWiring.NONE

    /** Calls [action] with each net whose wiring is not what it was in [older], an earlier state. */
    fun forEachChangedNet(older: Connectivity, action: (Int) -> Unit) = wirings.changesSince(older.wirings) { net, _, _ -> action(net) }

    /** How many lines are still to be routed. */
    val gapCount: Int get() {
        val all = wirings.items.toList()
        return mapInParallel(all.chunked(CHUNK)) { chunk -> chunk.sumOf { it.gaps.size } }.sum()
    }

    fun nodes(key: ItemKey): List<Node> = ids(key).map(nodes::get)

    /** The nodes of the item of the board under [handle]: those of all pads of a footprint. */
    fun nodesOfItem(handle: Int): List<Node> = byItem.find(handle)?.map(nodes::get).orEmpty()

    private fun ids(key: ItemKey): List<Int> {
        val ids = byItem.find(key.handle) ?: return emptyList()
        if (key.part == ItemKey.Part.WHOLE) return ids.asList()
        return listOfNotNull(ids.search { nodes[it].key.compareTo(key) })
    }

    /** The nodes whose copper meets [node]'s, whatever their nets. */
    fun neighbours(node: Node): List<Node> {
        val id = byItem.find(node.key.handle)?.search { nodes[it].compareTo(node) } ?: return emptyList()
        return links.find(id)?.map(nodes::get).orEmpty().sorted()
    }

    /** The items whose copper meets that of [key], whatever their nets. */
    fun joinedTo(key: ItemKey): List<ItemKey> = nodes(key).flatMap(::neighbours).map { it.key }.distinct()

    /** Whether the hole at [key] has a ring on [layer], where that can depend on what is joined there. */
    fun hasRing(key: ItemKey, layer: Layer): Boolean {
        val node = nodes(key).singleOrNull() as? Node.Through ?: return true
        val stack = if (node is Node.ViaNode) node.via.stack else (node as Node.PadNode).pad.pad.stack
        if (layer !in node.layers || !stack.isRingOptional(layer)) return layer in node.layers
        val zoneLayers = if (node is Node.ViaNode) node.via.zoneLayers else (node as Node.PadNode).pad.pad.zoneLayers
        return when {
            stack.unusedRings == UnusedRings.ONLY_ENDS -> false
            zoneLayers != null && layer in zoneLayers -> true
            else -> isJoined(key, layer) { it !is Node.Island && it !is Node.ShapeNode }
        }
    }

    /**
     * Whether something of its net joins the item [key] on [layer], other than what is in the same footprint and what depends
     * on the item itself. Only nodes that are [wanted] count.
     */
    fun isJoined(key: ItemKey, layer: Layer, wanted: (Node) -> Boolean = { true }): Boolean {
        val footprint = if (key.part == ItemKey.Part.WHOLE) null else key.handle
        return nodes(key).any { node ->
            neighbours(node).any { other ->
                layer in other.layers && other.net == node.net && other.key.handle != footprint && wanted(other) &&
                    holdsRing(node, other, layer)
            }
        }
    }

    private fun holdsRing(node: Node, other: Node, layer: Layer): Boolean = when (other) {
        is Node.Through -> {
            val bothDepend = node is Node.PadNode && other is Node.PadNode && losesInnerRings(node) && losesInnerRings(other)
            !bothDepend && meet(node, other, layer)
        }
        is Node.Island -> node !is Node.Through || other.area.outline(0).points.toList().any { !node.ringed(layer).contains(it) }
        else -> true
    }

    private fun losesInnerRings(node: Node.PadNode) = node.pad.pad.stack.unusedRings.let {
        it == UnusedRings.REMOVE || it == UnusedRings.KEEP_ENDS
    }

    /** This for [board], an edited version of the board it was made for. */
    fun after(board: Board): Connectivity {
        if (board.layers.enabled != this.board.layers.enabled || board.setup.stackup != this.board.setup.stackup) return of(board)
        val changed = IntList()
        board.items.changesSince(this.board.items) { handle, before, after ->
            if (!hasSameCopper(before, after)) changed.add(handle)
        }
        return Update(board).run {
            replace(changed)
            result()
        }
    }

    /** This with each track, via and shape on the net of the pads or zones it is joined to. */
    fun settled(): Connectivity {
        if (unsettled.isEmpty()) return this
        val update = Update(board)
        unsettled.forEach(update::followZones)
        update.followPads(unsettled)
        return update.result(isSettled = true)
    }

    /** Changes to the nodes under way. */
    private inner class Update(private var board: Board) {
        private val nodes = this@Connectivity.nodes.edit()
        private val links = this@Connectivity.links.edit()
        private var tree = this@Connectivity.tree
        private val byItem = this@Connectivity.byItem.edit()
        private val items = board.items.edit()
        private var isBoardEdited = false

        /** Nodes that are new or have other links or another net. */
        private val touched = HashSet<Int>()
        private val nets = HashMap<Int, HashSet<Int>>()

        /** The nodes of the nets that change. */
        private fun idsOf(net: Int) = nets.getOrPut(net) { HashSet(byNet.find(net)?.asList().orEmpty()) }

        /** Makes the nodes of all items under [handles] anew. */
        fun replace(handles: IntList) {
            val gone = HashSet<Int>()
            handles.forEach { handle -> byItem.find(handle)?.forEach(gone::add) }
            for (id in gone) links[id].forEach { if (it !in gone) touched += it }
            for (id in touched) links[id] = links[id].filter { it !in gone }.toIntArray()
            val isNewTree = gone.size * FEW_OF > this@Connectivity.tree.size
            for (id in gone) {
                if (!isNewTree) tree = tree.without(id, nodes[id].box)
                remove(id)
            }
            val added = IntList()
            val footprints = ArrayList<Pair<Footprint, IntArray>>()
            val news = mapInParallel(handles.toIntArray().asList().chunked(CHUNK)) { chunk -> chunk.map { nodesOf(board, it) } }.flatten()
            handles.toIntArray().forEachIndexed { i, handle ->
                byItem.remove(handle)
                if (news[i].isEmpty()) return@forEachIndexed
                val ids = IntArray(news[i].size) { nodes.add(news[i][it]) }
                byItem.put(handle, ids)
                for (id in ids) {
                    if (!isNewTree) tree = tree.with(id, nodes[id].box)
                    add(id)
                }
                ids.forEach(added::add)
                (board.items.find(handle) as? Footprint)?.let { footprints += it to ids }
            }
            if (isNewTree) tree = treeOfAll()
            linkAll(added.toIntArray())
            for ((footprint, ids) in footprints) linkJumpers(footprint, ids)
        }

        private fun treeOfAll(): BoxTree {
            val ids = IntList()
            val boxes = ArrayList<Box>()
            nodes.table().forEach { id, node ->
                ids.add(id)
                boxes += node.box
            }
            return BoxTree.of(boxes, ids.toIntArray())
        }

        private fun remove(id: Int) {
            val node = nodes[id]
            links.remove(id)
            idsOf(node.net) -= id
            nodes.remove(id)
        }

        private fun add(id: Int) {
            val node = nodes[id]
            links.put(id, NO_LINKS)
            idsOf(node.net) += id
            touched += id
        }

        /** Links all of [ids], which have no links yet, with what they meet. */
        private fun linkAll(ids: IntArray) {
            val table = nodes.table()
            val met = metBy(ids.asList(), table::get, tree)
            val added = HashMap<Int, IntList>()
            ids.forEachIndexed { i, id ->
                met[i].forEach { other ->
                    added.getOrPut(id) { IntList() }.add(other)
                    added.getOrPut(other) { IntList() }.add(id)
                }
            }
            for ((id, others) in added) {
                links[id] = links[id] + others.toIntArray().distinct().sorted()
                touched += id
            }
        }

        private fun link(a: Int, b: Int) {
            if (a == b || b in links[a]) return
            links[a] = links[a] + b
            links[b] = links[b] + a
        }

        private fun linkJumpers(footprint: Footprint, ids: IntArray) = forEachJumper(footprint, ids, nodes::get, ::link)

        private fun setNet(id: Int, net: Int) {
            val node = nodes[id]
            isBoardEdited = true
            idsOf(node.net) -= id
            idsOf(net) += id
            nodes[id] = node.withNet(net)
            val item = items[node.key.handle]
            items[node.key.handle] = when (item) {
                is TrackSegment -> item.copy(net = net)
                is TrackArc -> item.copy(net = net)
                is Via -> item.copy(net = net)
                is BoardShape -> item.copy(net = net)
                else -> error("the net of $node is its own")
            }
        }

        /** Gives a via that only zones join the net of one of them, unless it has that of any. */
        fun followZones(id: Int) {
            val via = nodes.find(id) as? Node.ViaNode ?: return
            if (!via.followsNet) return
            val joined = links[id].map(nodes::get)
            if (joined.any { it !is Node.Island }) return
            val zones = joined.filterNot { (it as Node.Island).isThieving }.map { it.net }
            if (zones.isNotEmpty() && via.net !in zones) setNet(id, zones.min())
        }

        /** All that is joined to [id] other than by zones, itself among them. */
        private fun joinedTo(id: Int, seen: MutableSet<Int>): IntArray {
            val group = IntList().apply { add(id) }
            var next = 0
            while (next < group.size) {
                for (other in links[group[next++]]) if (nodes[other] !is Node.Island && seen.add(other)) group.add(other)
            }
            return group.toIntArray()
        }

        /** Spreads the nets of pads over all that is joined to them other than by zones, around each of [ids]. */
        fun followPads(ids: IntArray) {
            val seen = HashSet<Int>()
            for (id in ids) {
                if (nodes.find(id).let { it == null || it is Node.Island } || !seen.add(id)) continue
                val members = joinedTo(id, seen)
                val cluster = Cluster(members.map(nodes::get).sorted())
                if (cluster.isConflicting || cluster.net == Nets.NONE) continue
                members.filter { member ->
                    nodes[member].let { it.followsNet && it.net != cluster.net }
                }.forEach { setNet(it, cluster.net) }
            }
        }

        fun result(isSettled: Boolean = false): Connectivity {
            val newNodes = nodes.table()
            val newLinks = links.table()
            val byNet = this@Connectivity.byNet.edited {
                for ((net, ids) in nets) if (ids.isEmpty()) remove(net) else put(net, ids.toIntArray().also { it.sort() })
            }
            // A net is only worked out again where a node of it, or what that is joined to, is another.
            val changedNets = HashSet(nets.keys)
            for (id in touched) newNodes.find(id)?.let { changedNets += it.net }
            val wirings = this@Connectivity.wirings.edited {
                for (net in changedNets) {
                    val ids = byNet.find(net)
                    if (ids == null || net == Nets.NONE) remove(net) else put(net, NetWiring(net, ids, newNodes, newLinks))
                }
            }
            val newBoard = if (isBoardEdited) board.copy(items = items.table()) else board
            val rest = if (isSettled) NO_LINKS else (touched + unsettled.filter { it in newNodes }).toIntArray().also { it.sort() }
            return Connectivity(newBoard, Graph(newNodes, newLinks, tree, byItem.table()), byNet, wirings, rest)
        }
    }

    /** The [nodes], which of them are joined by [links], and those of an item of the board, by its handle. */
    private class Graph(val nodes: Table<Node>, val links: Table<IntArray>, val tree: BoxTree, val byItem: Table<IntArray>)

    companion object {
        internal val NO_LINKS = IntArray(0)

        fun of(board: Board): Connectivity {
            val all = ArrayList<Node>()
            val byItem = Table<IntArray>().edited {
                board.items.forEach { handle, _ ->
                    val from = all.size
                    all += nodesOf(board, handle)
                    if (all.size > from) put(handle, IntArray(all.size - from) { from + it })
                }
            }
            val nodes = Table.of(all)
            val tree = BoxTree.of(all.map { it.box })
            val found = Array(all.size) { IntList(2) }
            metBy(all.indices.toList(), all::get, tree).forEachIndexed { id, others ->
                others.forEach { other ->
                    found[id].add(other)
                    found[other].add(id)
                }
            }
            byItem.forEach { handle, ids ->
                (board.items[handle] as? Footprint)?.let { footprint ->
                    forEachJumper(footprint, ids, all::get) { a, b ->
                        if (a != b && !found[a].contains(b)) {
                            found[a].add(b)
                            found[b].add(a)
                        }
                    }
                }
            }
            val links = Table.of(found.map { it.toIntArray() })
            val byNet = Table<IntArray>().edited {
                all.indices.groupBy { all[it].net }.forEach { (net, ids) -> put(net, ids.toIntArray()) }
            }
            val wirings = Table<NetWiring>().edited {
                byNet.forEach { net, ids -> if (net != Nets.NONE) put(net, NetWiring(net, ids, nodes, links)) }
            }
            return Connectivity(board, Graph(nodes, links, tree, byItem), byNet, wirings, IntArray(all.size) { it })
        }

        /** The nodes in [tree] that each of [ids] meets, those of two of them that meet only for one. */
        private fun metBy(ids: List<Int>, node: (Int) -> Node, tree: BoxTree): List<IntList> {
            // The indexes of the largest islands take longest, and all threads would wait for each of them.
            val islands = ids.map(node).filterIsInstance<Node.Island>().sortedByDescending { it.area.cornerCount }
            forEachInParallel(islands.size) { i -> islands[i].index }
            val own = ids.toHashSet()
            fun metBy(id: Int): IntList {
                val met = IntList(2)
                val mine = node(id)
                tree.forEach(mine.box) { other ->
                    val isOther = other < id || (other != id && other !in own)
                    if (isOther && meet(mine, node(other))) met.add(other)
                }
                return met
            }
            return mapInParallel(ids.chunked(CHUNK)) { chunk -> chunk.map(::metBy) }.flatten()
        }

        private inline fun <T, R : Any> mapInParallel(all: List<T>, crossinline change: (T) -> R): List<R> =
            mapInParallel(all.size) { change(all[it]) }

        /** So much goes to a thread at once. */
        private const val CHUNK = 16

        /** Where more than one node in so many goes, the tree is faster made anew than changed. */
        private const val FEW_OF = 12

        /** Calls [link] with each two pads that a jumper joins, or that are joined inside the part. */
        private inline fun forEachJumper(footprint: Footprint, ids: IntArray, node: (Int) -> Node, link: (Int, Int) -> Unit) {
            if (!footprint.sameNumbersAreJoined && footprint.jumpers.isEmpty()) return
            val byNumber = ids.groupBy { footprint.pads[node(it).key.index].number }
            val groups = footprint.jumpers.map { numbers -> numbers.flatMap { byNumber[it].orEmpty() } } +
                if (footprint.sameNumbersAreJoined) byNumber.values else emptyList()
            for (group in groups) for (i in group.indices) for (k in 0 until i) link(group[i], group[k])
        }

        private fun hasSameCopper(before: BoardItem?, after: BoardItem?): Boolean = when {
            before is Footprint && after is Footprint ->
                before.pads === after.pads && before.transform == after.transform &&
                    before.sameNumbersAreJoined == after.sameNumbersAreJoined && before.jumpers == after.jumpers
            before is Zone && after is Zone ->
                before.net == after.net && before.layers == after.layers &&
                    before.style.mode == after.style.mode && before.fills == after.fills
            else -> !(before.hasCopper() || after.hasCopper())
        }

        private fun BoardItem?.hasCopper() = this is Track || this is Via || this is Footprint || this is Zone || this is BoardShape
    }
}

/** The one of these numbers for which [order] gives 0, where it rises from one to the next. */
private inline fun IntArray.search(order: (Int) -> Int): Int? {
    var from = 0
    var to = lastIndex
    while (from <= to) {
        val middle = (from + to) ushr 1
        val side = order(this[middle])
        if (side == 0) return this[middle]
        if (side < 0) from = middle + 1 else to = middle - 1
    }
    return null
}

private fun IntArray.without(value: Int): IntArray = indexOf(value).let { at ->
    if (at < 0) this else IntArray(size - 1) { if (it < at) this[it] else this[it + 1] }
}

private fun IntList.contains(value: Int): Boolean {
    for (i in indices) if (this[i] == value) return true
    return false
}
